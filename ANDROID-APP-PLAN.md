# Next Cut Android

Native Kotlin + Jetpack Compose Android application.

## Implemented
- App display name: Next Cut
- Stable application ID: com.erivo.motionstudio
- Material 3 Compose interface
- Bengali / English language toggle
- Light / dark theme toggle, persisted with DataStore
- Rounded pill-shaped bottom navigation
- ZIP document picker with persisted read permission where supported
- ZIP integrity and safety checks on-device: invalid paths, entry count, archive size, Remotion package.json and source/composition presence
- GitHub Actions debug APK build (latest verified run #6 succeeded)

## GitHub-only rendering pipeline added
- A **Next Cut GitHub ZIP Render** workflow starts automatically when a complete job manifest is committed under `.nextcut/jobs/<job-id>/job.json`.
- The Android client is intended to split the selected ZIP into 20 MB chunks, upload each chunk to this same repository, then commit the manifest last. This prevents the workflow starting before the upload is complete.
- The workflow reassembles the ZIP, checks its SHA-256, validates and safely extracts the project, installs dependencies, renders H.264 MP4, and uploads the MP4 as a 7-day Actions artifact.
- After rendering, the workflow attempts to remove uploaded source chunks from the repository.
- Required ZIP structure and the `next-cut.project.json` contract are documented in `remotion-contract/NEXT-CUT-PROJECT-FORMAT.md`.
- Gemini project-builder prompt is provided in `prompts/GEMINI-NEXT-CUT-PROJECT-BUILDER.md`.
- This design uses the existing GitHub repository and GitHub Actions only; no Render/Firebase/external hosting server is part of the planned architecture.

## Still required for full Android integration
1. Deploy a secure authenticated upload gateway with durable/temporary ZIP storage.
2. Keep the GitHub token on the server only; never place it in the APK.
3. Connect Android upload to the gateway using resumable chunks and WorkManager foreground notifications.
4. Have the gateway dispatch the Remotion workflow, track its run, and proxy the MP4 artifact back to the app.
5. Add Media3 preview, download/share, and persistent render history.
6. Add an in-app update checker and installer flow.

## Current limitations
The GitHub Actions render pipeline exists, but the Android app does not yet upload chunks, commit the final manifest, track workflow runs, or download and preview the MP4. The next app integration requires a user-authorized GitHub credential. A fine-grained Personal Access Token scoped only to this repository (Contents: read/write; Actions: read) can be stored encrypted using Android Keystore. No token will be hardcoded in the APK or committed to GitHub. GitHub Actions usage limits and repository storage limits still apply.

## Signing and updates
The current CI artifact is a debug APK. Before public release/update distribution, create one permanent private release keystore and store it in GitHub Actions secrets. Never commit the keystore or passwords. All later releases must use the same keystore, alias and application ID. A debug APK cannot be used as the permanent update signature.
