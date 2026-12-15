# ERIVO Motion Studio

Mobile-first, API-free Gemini App workflow for documentary project preparation.

## How it works
1. Enter a topic and project settings.
2. Choose a master task or an individual production stage.
3. Copy the generated instruction and open Gemini.
4. In Gemini, use **Task** if your account has access. Otherwise paste it into a normal Gemini chat.
5. Download the files Gemini actually creates.
6. Import those files into ERIVO and export a ZIP.
7. Open that ZIP in your separate Remotion Render App.

## Important regional limitation
Google's current help page says Gemini Tasks without a paid AI subscription are available only in Australia, Canada, India, Japan, South Korea and the US. In other supported countries, including Bangladesh, Google AI Pro or Ultra is required. ERIVO therefore does not claim to activate Tasks or bypass Google's account/region checks. The ordinary Gemini chat handoff is the fallback.

## No API
- No Gemini API key, SDK, API endpoint, or paid API call is used.
- ERIVO cannot read Gemini's private task state or trigger internal Gemini app actions. You copy prompts, use Gemini, then manually import downloaded files.
- Image/audio generation and ZIP export depend on the features exposed by your Gemini account. The prompts explicitly ask Gemini to report unavailable outputs instead of fabricating them.

## ZIP export
The browser creates a ZIP from imported files and adds an import manifest. The exact importer contract of the separate Remotion Render App has not yet been verified, so this ZIP is a structured handoff package, not a guarantee of direct compatibility. Do not treat an imported draft SRT as audio-synchronized. Final SRT timing must be based on the actual audio.

## Development
Node.js 20+:
```bash
npm install
npm run dev
```
Production:
```bash
npm run build
npm start
```


## FFmpeg MP4 rendering (GitHub Actions)

The repository now includes a manual FFmpeg render workflow:
- `.github/workflows/render-video.yml`
- `scripts/render_ffmpeg.py`
- `remotion-contract/FFMPEG-RENDER.md`

Put a Gemini-produced project in `render-input/` using the documented `scene_plan.json`, narration audio, images and optional SRT. Then open **Actions → ERIVO FFmpeg MP4 Render → Run workflow**. When it finishes, download the MP4 from the workflow artifact.

**Current status:** this adds the repository-side FFmpeg renderer and manual Actions run. The existing web app is not yet wired to upload project assets, start Actions, show live workflow progress, or download the MP4 inside the app. That next integration needs a server-side GitHub token configured as a deployment secret. Do not expose that token in frontend code.
