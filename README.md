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


## Next Cut Android and Remotion workflow

The native Android app is named **Next Cut**. The latest verified debug APK is built by the **Build Next Cut Android APK** workflow.

A separate **Next Cut Remotion ZIP Render** workflow is now available:
1. Build a Remotion ZIP using the instructions in `prompts/GEMINI-NEXT-CUT-PROJECT-BUILDER.md`.
2. Ensure the ZIP includes `next-cut.project.json` as described in `remotion-contract/NEXT-CUT-PROJECT-FORMAT.md`.
3. Host the ZIP at a temporary HTTPS download URL.
4. Open GitHub Actions → **Next Cut Remotion ZIP Render** → **Run workflow**, then provide the HTTPS URL.
5. Download the `next-cut-mp4-…` artifact after the run succeeds.

The Android app does not yet connect to this workflow. A secure upload gateway, job tracking, artifact proxy, and Android background upload integration are still required. Keep GitHub credentials on the server; never add a GitHub token to the APK.


## GitHub-only Next Cut render flow

Next Cut's planned production flow uses this repository and GitHub Actions only; it does not require Render, Firebase, or a separate hosting server.

The workflow `Next Cut GitHub ZIP Render` starts when the app commits `.nextcut/jobs/<job-id>/job.json`. The client must upload all ZIP chunks first and commit this manifest last. The workflow reassembles and SHA-256-checks the ZIP, validates the Remotion project, renders MP4, and publishes a 7-day Actions artifact. Source chunks are removed after the workflow finishes.

The Android upload client is not yet connected. It needs a user-authorized fine-grained GitHub token scoped to this repository (Contents read/write and Actions read), stored encrypted on the device. Never paste a token into source code, commit it, or bake it into the APK.
