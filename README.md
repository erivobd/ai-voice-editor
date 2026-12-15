# ERIVO Motion Studio

Gemini-powered automatic documentary production studio. This repository replaces the previous AI Voice Editor application. The old commits remain available in Git history, but the current main branch is a clean new project.

## Workflow
1. Enter a documentary topic and production settings.
2. Gemini researches and drafts Bengali narration.
3. Gemini TTS generates narration audio.
4. Gemini image generation creates scene visuals.
5. Audio-aligned SRT subtitles are generated and validated.
6. Scene planner creates a Remotion-compatible scene plan and code.
7. Validator checks assets and timing references.
8. Exporter packages a ZIP for the separate Remotion Render App.

## Architecture
- `src/`: React + Vite mobile-first studio UI.
- `server/`: Express API; Gemini credentials stay server-side.
- `server/engines/`: script, voice, image, subtitle, scene and export engines.
- `server/pipeline/`: orchestration, persistence, retries and validation.
- `prompts/`: versioned Gemini prompt templates.
- `schemas/`: strict project, scene and export contracts.
- `remotion-contract/`: handoff contract for the external renderer.

## Requirements
Node.js 20+, Gemini API key, and FFmpeg for audio inspection/normalization.

## Development
```bash
npm install
cp .env.example .env
npm run dev
```

Set `GEMINI_API_KEY` in the server environment. Never expose API keys in browser code or exported ZIPs.

## Rules
- Auto mode is the default, but every pipeline stage is checkpointed and resumable.
- Voice audio is authoritative for subtitle timing. Never fabricate precise SRT timestamps from script text alone.
- Failed images retry individually.
- Model IDs are configurable because availability and quotas change.
- Export must match the external Render App's actual importer/schema. Do not guess compatibility.
- This repository does not render MP4; the external Remotion Render App does.

## Status
Foundation scaffold. Generation engines, persistent job storage, audio alignment and ZIP export are next.
