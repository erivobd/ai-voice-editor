#!/usr/bin/env python3
"""Render an ERIVO scene_plan.json project to MP4 with FFmpeg.

Supported input layout:
  <project_dir>/scene_plan.json
  <project_dir>/audio/voice.mp3 (or audio_file from scene plan)
  <project_dir>/visuals/scene-001.png (or image/image_path per scene)
  <project_dir>/subtitles/captions.srt (optional)

scene_plan.json:
  {"scenes":[{"image":"visuals/scene-001.png","duration_sec":12}, ...]}
Scene duration may also be named "duration" (seconds). If omitted, the
audio duration is split evenly across scenes. All paths are relative to
project_dir. The full narration audio is muxed once across the slideshow.
"""
import json
import os
import shlex
import subprocess
import sys
import tempfile
from pathlib import Path

def run(cmd):
    print("+", shlex.join([str(x) for x in cmd]), flush=True)
    subprocess.run([str(x) for x in cmd], check=True)

def probe_duration(path):
    result = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration",
         "-of", "default=noprint_wrappers=1:nokey=1", str(path)],
        check=True, capture_output=True, text=True
    )
    return float(result.stdout.strip())

def load_project(root):
    plan_path = root / "scene_plan.json"
    if not plan_path.is_file():
        raise ValueError(f"Missing {plan_path}")
    plan = json.loads(plan_path.read_text(encoding="utf-8"))
    scenes = plan.get("scenes")
    if not isinstance(scenes, list) or not scenes:
        raise ValueError("scene_plan.json must contain a non-empty 'scenes' array")
    audio_value = plan.get("audio_file") or "audio/voice.mp3"
    audio = (root / audio_value).resolve()
    if not audio.is_file():
        candidates = [root / "audio/voice.wav", root / "voice.mp3", root / "voice.wav"]
        audio = next((p for p in candidates if p.is_file()), None)
    if audio is None or not audio.is_file():
        raise ValueError("Narration audio not found. Expected audio/voice.mp3 or audio_file in scene_plan.json")
    normalized = []
    for index, scene in enumerate(scenes, 1):
        image_value = scene.get("image") or scene.get("image_path") or scene.get("visual")
        if not image_value:
            raise ValueError(f"Scene {index} is missing image/image_path")
        image = (root / image_value).resolve()
        if not image.is_file():
            raise ValueError(f"Scene {index} image not found: {image_value}")
        duration = scene.get("duration_sec", scene.get("duration"))
        normalized.append({"image": image, "duration": float(duration) if duration else None})
    subtitle_value = plan.get("subtitle_file") or "subtitles/captions.srt"
    subtitles = (root / subtitle_value).resolve()
    if not subtitles.is_file():
        subtitles = None
    return plan, normalized, audio, subtitles

def validate(root):
    _, scenes, audio, subtitles = load_project(root)
    print(f"VALID: {len(scenes)} scenes; audio={audio}; subtitles={subtitles or 'none'}")

def render(root, output, fps):
    plan, scenes, audio, subtitles = load_project(root)
    audio_duration = probe_duration(audio)
    missing = [s for s in scenes if not s["duration"] or s["duration"] <= 0]
    if missing:
        each = audio_duration / len(scenes)
        for scene in scenes:
            if not scene["duration"] or scene["duration"] <= 0:
                scene["duration"] = each
    total = sum(s["duration"] for s in scenes)
    if total < audio_duration:
        scenes[-1]["duration"] += audio_duration - total
    output = Path(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="erivo-render-") as temp:
        temp = Path(temp)
        clips = []
        for i, scene in enumerate(scenes, 1):
            clip = temp / f"scene-{i:04d}.mp4"
            frames = max(1, round(scene["duration"] * fps))
            vf = (
                "scale=1920:1080:force_original_aspect_ratio=increase,"
                "crop=1920:1080,"
                "zoompan=z='min(zoom+0.0007,1.08)':d=1:"
                "x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':s=1920x1080:fps=" + str(fps) + ","
                "setsar=1,format=yuv420p"
            )
            run(["ffmpeg", "-y", "-loop", "1", "-i", scene["image"],
                 "-vf", vf, "-frames:v", str(frames), "-r", str(fps),
                 "-an", "-c:v", "libx264", "-preset", "veryfast",
                 "-crf", "20", str(clip)])
            clips.append(clip)
        concat_file = temp / "concat.txt"
        concat_file.write_text("".join(f"file '{p.as_posix()}'\n" for p in clips), encoding="utf-8")
        silent = temp / "slideshow.mp4"
        run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(concat_file),
             "-c", "copy", str(silent)])
        cmd = ["ffmpeg", "-y", "-i", str(silent), "-i", str(audio)]
        if subtitles:
            # Copy subtitles into a safe temporary path to avoid filter escaping problems.
            srt_copy = temp / "captions.srt"
            srt_copy.write_bytes(subtitles.read_bytes())
            cmd += ["-vf", f"subtitles={srt_copy.as_posix()}:charenc=UTF-8"]
        cmd += ["-map", "0:v:0", "-map", "1:a:0", "-c:v", "libx264",
                "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "192k", "-t", str(audio_duration),
                "-movflags", "+faststart", "-r", str(fps), str(output)]
        run(cmd)
    print(f"RENDER_COMPLETE: {output} ({output.stat().st_size} bytes)", flush=True)

def main():
    if len(sys.argv) < 3 or sys.argv[1] not in ("validate", "render"):
        raise SystemExit("Usage: render_ffmpeg.py validate PROJECT_DIR | render PROJECT_DIR OUTPUT.mp4 [FPS]")
    root = Path(sys.argv[2]).resolve()
    if sys.argv[1] == "validate":
        validate(root)
    else:
        render(root, sys.argv[3], int(sys.argv[4]) if len(sys.argv) > 4 else 30)

if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr, flush=True)
        raise
