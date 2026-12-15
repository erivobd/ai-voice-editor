# FFmpeg Render Input Contract

The repository now contains a GitHub Actions workflow that renders an MP4 using FFmpeg.

## Required input folder
Place the Gemini-produced project files in a repository folder, default: `render-input/`.

```
render-input/
  scene_plan.json
  audio/
    voice.mp3
  visuals/
    scene-001.png
    scene-002.png
  subtitles/
    captions.srt
```

## scene_plan.json
Minimum supported format:

```json
{
  "audio_file": "audio/voice.mp3",
  "subtitle_file": "subtitles/captions.srt",
  "scenes": [
    { "image": "visuals/scene-001.png", "duration_sec": 12 },
    { "image": "visuals/scene-002.png", "duration_sec": 15 }
  ]
}
```

Paths are relative to `render-input/`. Each scene needs an existing image. Durations are in seconds; when omitted, the renderer divides the narration duration evenly across scenes. The narration audio is muxed once across the full slideshow. SRT is optional and is burned into the video when present.

## Run
Open **Actions → ERIVO FFmpeg MP4 Render → Run workflow**. Select the input folder and output filename. When the job completes, download the `erivo-mp4-...` artifact. Artifacts are retained for 7 days.

## Important current limitation
This first integration adds a working manual GitHub Actions rendering path. The current web UI does not yet upload Gemini files to the repository, dispatch this workflow, poll its progress, or fetch the resulting MP4 into the app. Those app-to-Actions features require a server-side GitHub token stored as a deployment secret and a follow-up backend integration. Never put a GitHub token in browser code.
