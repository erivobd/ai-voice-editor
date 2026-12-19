import path from "node:path";
import fs from "node:fs";
const { bundle } = await import("@remotion/bundler");
const renderer = await import("@remotion/renderer");
const { selectComposition, renderMedia, combineChunks } = renderer;
if (typeof combineChunks !== "function") {
  throw new Error("Five-runner rendering needs @remotion/renderer v4.0.279 or newer (combineChunks() is unavailable). Update the Remotion dependencies in the submitted project ZIP.");
}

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
  const values = [];
  for (let i = 0; i < CHUNK_COUNT; i++) {
    const response = await fetch(api + "/" + JOB_DIR + "/chunk-progress-" + i + ".json?ref=main", { headers });
    if (response.ok) {
      const value = await response.json();
      try {
        const decoded = JSON.parse(Buffer.from(value.content, "base64").toString("utf8"));
        values.push(Number(decoded.progress) || 0);
      } catch { values.push(0); }
    } else values.push(0);
  }
  const average = values.reduce((sum, value) => sum + value, 0) / CHUNK_COUNT;
  const percent = Math.min(95, 10 + Math.floor(average * 85));
  const progressPath = JOB_DIR + "/progress.json";
  for (let attempt = 0; attempt < 7; attempt++) {
    try {
      const get = await fetch(api + "/" + progressPath + "?ref=main", { headers });
      let sha;
      let oldPercent = 0;
      if (get.ok) {
        const current = await get.json();
        sha = current.sha;
        try { oldPercent = Number(JSON.parse(Buffer.from(current.content, "base64").toString("utf8")).percent) || 0; } catch {}
      } else if (get.status !== 404) throw new Error("Progress read failed: " + get.status);
      const nextPercent = Math.max(oldPercent, percent);
      const result = await fetch(api + "/" + progressPath, {
        method: "PUT",
        headers: { ...headers, "Content-Type": "application/json" },
        body: JSON.stringify({
          message: "[skip ci] Next Cut parallel render " + nextPercent + "%",
          content: Buffer.from(JSON.stringify({
            percent: nextPercent,
            phase: "Rendering",
            message: "৫টি Runner একসঙ্গে ফ্রেম রেন্ডার করছে (" + Math.round(average * 100) + "% সম্পন্ন)",
            updatedAt: new Date().toISOString(),
            completedChunks: values.filter((value) => value >= 1).length,
            totalChunks: CHUNK_COUNT,
            runners: values.map((value, index) => ({
              runner: index + 1,
              progress: Math.round(Math.max(0, Math.min(1, value)) * 100),
              status: value >= 1 ? "completed" : value > 0 ? "running" : "queued",
            })),
          })).toString("base64"),
          branch: "main",
          ...(sha ? { sha } : {}),
        }),
      });
      if (result.ok) return;
      if (![409, 422, 429].includes(result.status) && result.status < 500) throw new Error("Progress publish failed: " + result.status + " " + await result.text());
    } catch (error) {
      if (attempt === 6) console.warn("Central progress update skipped: " + error.message);
    }
    await new Promise((resolve) => setTimeout(resolve, 350 * (attempt + 1)));
  }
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
  const useAac = framesPerChunk > 4;
  const videoFile = path.join(CHUNK_DIR, "chunk-" + index + ".ts");
  const audioFile = path.join(CHUNK_DIR, "chunk-" + index + (useAac ? ".aac" : ".wav"));
  console.log("Runner " + (index + 1) + "/5 rendering frames " + start + "-" + end + " of " + composition.durationInFrames);
  await publishChunkProgress(index, 0, "Rendering frames " + start + "-" + end);
  let lastProgress = -1;
  await renderMedia({
    composition, serveUrl,
    codec: "h264-ts",
    audioCodec: useAac ? "aac" : "pcm-16",
    forSeamlessAacConcatenation: useAac,
    enforceAudioTrack: true,
    separateAudioTo: audioFile,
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
  if (!fs.existsSync(videoFile) || !fs.existsSync(audioFile)) throw new Error("Runner " + (index + 1) + " did not produce both video and audio chunks.");
  console.log("Runner " + (index + 1) + "/5 completed.");
} else if (MODE === "combine") {
  const { composition } = await getComposition();
  const framesPerChunk = Math.ceil(composition.durationInFrames / CHUNK_COUNT);
  const useAac = framesPerChunk > 4;
  const count = Math.min(CHUNK_COUNT, Math.ceil(composition.durationInFrames / framesPerChunk));
  const videoFiles = [];
  const audioFiles = [];
  for (let i = 0; i < count; i++) {
    const video = path.join(CHUNK_DIR, "chunk-" + i + ".ts");
    const audio = path.join(CHUNK_DIR, "chunk-" + i + (useAac ? ".aac" : ".wav"));
    if (!fs.existsSync(video) || !fs.existsSync(audio)) throw new Error("Missing output from parallel runner " + (i + 1));
    videoFiles.push(video);
    audioFiles.push(audio);
  }
  const outputLocation = path.resolve(process.env.GITHUB_WORKSPACE, OUT);
  console.log("Combining " + count + " ordered chunks into " + outputLocation);
  await combineChunks({
    videoFiles, audioFiles, outputLocation,
    codec: "h264",
    audioCodec: useAac ? "aac" : null,
    fps: composition.fps,
    framesPerChunk,
    preferLossless: false,
    compositionDurationInFrames: composition.durationInFrames,
    onProgress: ({ totalProgress }) => console.log("Combining output: " + Math.round(totalProgress * 100) + "%"),
  });
  if (!fs.existsSync(outputLocation) || fs.statSync(outputLocation).size === 0) throw new Error("Final MP4 was not created.");
  console.log("Final MP4 ready: " + outputLocation);
} else {
  throw new Error("Unknown mode: " + MODE);
}
