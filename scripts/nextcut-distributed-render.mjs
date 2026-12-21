import path from "node:path";
import fs from "node:fs";
import { spawnSync } from "node:child_process";
const { bundle } = await import("@remotion/bundler");
const renderer = await import("@remotion/renderer");
const { selectComposition, renderMedia } = renderer;
const MODE = process.argv[2] || "worker";
const ROOT = process.env.PROJECT_ROOT;
const ENTRY = process.env.ENTRY;
const COMP = process.env.COMP;
const OUT = process.env.OUT;
const JOB_ID = process.env.JOB_ID;
const GH_TOKEN = process.env.GH_TOKEN;
const REPO = process.env.GITHUB_REPOSITORY || "erivobd/ai-voice-editor";
const JOB_DIR = process.env.JOB_DIR;
const CHUNK_DIR = process.env.CHUNK_DIR || "/tmp/nextcut-chunks";
const CHUNK_COUNT = 5;

if (!ROOT || !ENTRY || !COMP || !OUT) throw new Error("Missing project configuration.");
if (!JOB_ID || !JOB_DIR || !GH_TOKEN) throw new Error("Missing GitHub progress configuration.");

const api = "https://api.github.com/repos/" + REPO + "/contents";
const headers = {
  Authorization: "Bearer " + GH_TOKEN,
  Accept: "application/vnd.github+json",
  "X-GitHub-Api-Version": "2022-11-28",
};

async function putJson(filePath, payload, message) {
  for (let attempt = 0; attempt < 7; attempt++) {
    try {
      const get = await fetch(api + "/" + filePath + "?ref=main", { headers });
      let sha;
      if (get.ok) sha = (await get.json()).sha;
      else if (get.status !== 404) throw new Error("Read " + filePath + ": " + get.status);
      const put = await fetch(api + "/" + filePath, {
        method: "PUT",
        headers: { ...headers, "Content-Type": "application/json" },
        body: JSON.stringify({
          message,
          content: Buffer.from(JSON.stringify(payload)).toString("base64"),
          branch: "main",
          ...(sha ? { sha } : {}),
        }),
      });
      if (put.ok) return;
      const detail = await put.text();
      if (![409, 422, 429].includes(put.status) && put.status < 500) throw new Error("Write " + filePath + ": " + put.status + " " + detail);
      if (attempt === 6) throw new Error("Write " + filePath + ": " + put.status + " " + detail);
    } catch (error) {
      if (attempt === 6) {
        console.warn("Progress telemetry failed (render continues): " + error.message);
        return;
      }
    }
    await new Promise((resolve) => setTimeout(resolve, 350 * (attempt + 1)));
  }
}

async function publishChunkProgress(index, progress, message) {
  const statusPath = JOB_DIR + "/chunk-progress-" + index + ".json";
  const payload = { chunk: index, progress: Math.max(0, Math.min(1, progress)), message, updatedAt: new Date().toISOString() };
  await putJson(statusPath, payload, "[skip ci] Next Cut chunk " + (index + 1) + " progress");
  // Each of the five runners writes only its own chunk-progress file.
  // The Android client aggregates these five independent records. Avoiding
  // concurrent writes to one shared progress.json removes the main 409 hotspot.
}

async function getComposition() {
  const entryPoint = path.resolve(ROOT, ENTRY);
  const serveUrl = await bundle({ entryPoint });
  const composition = await selectComposition({ serveUrl, id: COMP });
  return { serveUrl, composition };
}

fs.mkdirSync(CHUNK_DIR, { recursive: true });

if (MODE === "worker") {
  const index = Number(process.env.CHUNK_INDEX);
  if (!Number.isInteger(index) || index < 0 || index >= CHUNK_COUNT) throw new Error("Invalid CHUNK_INDEX.");
  const { serveUrl, composition } = await getComposition();
  const framesPerChunk = Math.ceil(composition.durationInFrames / CHUNK_COUNT);
  const start = index * framesPerChunk;
  const end = Math.min(composition.durationInFrames - 1, start + framesPerChunk - 1);
  if (start > end) {
    await publishChunkProgress(index, 1, "No frames assigned to this runner");
    console.log("Runner " + (index + 1) + ": no frames assigned; skipped.");
    process.exit(0);
  }
  const videoFile = path.join(CHUNK_DIR, "chunk-" + index + ".ts");
  console.log("Runner " + (index + 1) + "/5 rendering MUTED video frames " + start + "-" + end + " of " + composition.durationInFrames);
  await publishChunkProgress(index, 0, "Rendering muted video frames " + start + "-" + end);
  let lastProgress = -1;
  await renderMedia({
    composition, serveUrl,
    codec: "h264-ts",
    muted: true,
    numberOfGifLoops: null,
    frameRange: [start, end],
    compositionStart: 0,
    crf: 20,
    x264Preset: "veryfast",
    concurrency: 2,
    outputLocation: videoFile,
    onProgress: ({ progress }) => {
      const step = Math.floor(progress * 20);
      if (step > lastProgress) {
        lastProgress = step;
        void publishChunkProgress(index, progress, "Runner " + (index + 1) + ": " + Math.round(progress * 100) + "%");
      }
    },
  });
  await publishChunkProgress(index, 1, "Runner " + (index + 1) + ": complete");
  if (!fs.existsSync(videoFile) || fs.statSync(videoFile).size === 0) throw new Error("Runner " + (index + 1) + " did not produce a muted video chunk.");
  console.log("Runner " + (index + 1) + "/5 completed.");
} else if (MODE === "combine") {
  const { serveUrl, composition } = await getComposition();
  const framesPerChunk = Math.ceil(composition.durationInFrames / CHUNK_COUNT);
  const count = Math.min(CHUNK_COUNT, Math.ceil(composition.durationInFrames / framesPerChunk));
  const videoFiles = [];
  for (let i = 0; i < count; i++) {
    const video = path.join(CHUNK_DIR, "chunk-" + i + ".ts");
    if (!fs.existsSync(video) || fs.statSync(video).size === 0) {
      throw new Error("Missing muted video output from parallel runner " + (i + 1));
    }
    videoFiles.push(video);
  }

  const outputLocation = path.resolve(process.env.GITHUB_WORKSPACE, OUT);
  const audioFile = path.join(CHUNK_DIR, "full-composition-audio.wav");
  const durationSeconds = composition.durationInFrames / composition.fps;
  console.log("Rendering one continuous audio track for the full composition (" + durationSeconds.toFixed(3) + " seconds).");
  await renderMedia({
    composition,
    serveUrl,
    codec: "wav",
    outputLocation: audioFile,
    concurrency: 2,
    onProgress: ({ progress }) => {
      const percent = Math.round(progress * 100);
      if (percent % 10 === 0) console.log("Full audio render: " + percent + "%");
    },
  });
  if (!fs.existsSync(audioFile) || fs.statSync(audioFile).size === 0) {
    throw new Error("Full-composition WAV audio was not created.");
  }

  console.log("Joining " + count + " muted video chunks and muxing the single continuous audio track.");
  const listPath = path.join(CHUNK_DIR, "video-concat.txt");
  const escape = (file) => path.resolve(file).replace(/'/g, "'\\''");
  fs.writeFileSync(listPath, videoFiles.map((file) => "file '" + escape(file) + "'").join("\n") + "\n");
  const ffmpeg = spawnSync("ffmpeg", [
    "-hide_banner", "-y",
    "-f", "concat", "-safe", "0", "-i", listPath,
    "-i", audioFile,
    "-map", "0:v:0", "-map", "1:a:0",
    "-c:v", "copy", "-c:a", "aac", "-b:a", "192k",
    "-t", durationSeconds.toFixed(6),
    "-af", "aresample=async=1:first_pts=0",
    "-movflags", "+faststart",
    outputLocation,
  ], { encoding: "utf8", maxBuffer: 16 * 1024 * 1024 });
  if (ffmpeg.error) throw ffmpeg.error;
  if (ffmpeg.status !== 0) {
    throw new Error("FFmpeg continuous-audio mux failed: " + (ffmpeg.stderr || ffmpeg.stdout || "unknown FFmpeg error").slice(-5000));
  }
  if (!fs.existsSync(outputLocation) || fs.statSync(outputLocation).size === 0) {
    throw new Error("Final MP4 was not created.");
  }

  const probe = spawnSync("ffprobe", [
    "-v", "error", "-show_entries", "format=duration",
    "-show_entries", "stream=codec_type,duration", "-of", "json", outputLocation,
  ], { encoding: "utf8", maxBuffer: 4 * 1024 * 1024 });
  if (probe.error || probe.status !== 0) {
    throw new Error("Final MP4 validation failed: ffprobe could not inspect the output.");
  }
  const metadata = JSON.parse(probe.stdout || "{}");
  const streams = metadata.streams || [];
  const videoStream = streams.find((stream) => stream.codec_type === "video");
  const audioStream = streams.find((stream) => stream.codec_type === "audio");
  if (!videoStream || !audioStream) {
    throw new Error("Final MP4 must contain both video and the continuous audio track.");
  }
  const actualDuration = Number(metadata.format?.duration || 0);
  const videoDuration = Number(videoStream.duration || actualDuration);
  const audioDuration = Number(audioStream.duration || actualDuration);
  const tolerance = Math.max(0.15, 2 / composition.fps);
  if (!Number.isFinite(actualDuration) || Math.abs(actualDuration - durationSeconds) > tolerance) {
    throw new Error("Final MP4 duration mismatch. Expected " + durationSeconds.toFixed(3) + "s, got " + actualDuration.toFixed(3) + "s.");
  }
  if (!Number.isFinite(videoDuration) || Math.abs(videoDuration - durationSeconds) > tolerance) {
    throw new Error("Final video duration mismatch. Expected " + durationSeconds.toFixed(3) + "s, got " + videoDuration.toFixed(3) + "s.");
  }
  if (!Number.isFinite(audioDuration) || Math.abs(audioDuration - durationSeconds) > tolerance) {
    throw new Error("Final audio duration mismatch. Expected " + durationSeconds.toFixed(3) + "s, got " + audioDuration.toFixed(3) + "s.");
  }
  console.log("Final MP4 validated: video=" + videoDuration.toFixed(3) + "s, audio=" + audioDuration.toFixed(3) + "s, chunks=" + count + ", continuous audio.");
  console.log("Final MP4 ready: " + outputLocation);
} else {
  throw new Error("Unknown mode: " + MODE);
}
