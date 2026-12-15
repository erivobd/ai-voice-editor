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

## Rendering foundation now added
- A separate **Next Cut Remotion ZIP Render** GitHub Actions workflow accepts a temporary HTTPS ZIP URL.
- ZIP validation and safe extraction script checks archive size, entry count, expanded size, traversal paths, symlinks, Remotion dependencies, project contract and entry-point existence.
- The workflow installs project dependencies, renders the named Remotion composition to H.264 MP4, and publishes a downloadable Actions artifact for 7 days.
- Required ZIP structure and the `next-cut.project.json` contract are documented in `remotion-contract/NEXT-CUT-PROJECT-FORMAT.md`.
- A Gemini project-builder prompt is provided in `prompts/GEMINI-NEXT-CUT-PROJECT-BUILDER.md`.

## Still required for full Android integration
1. Deploy a secure authenticated upload gateway with durable/temporary ZIP storage.
2. Keep the GitHub token on the server only; never place it in the APK.
3. Connect Android upload to the gateway using resumable chunks and WorkManager foreground notifications.
4. Have the gateway dispatch the Remotion workflow, track its run, and proxy the MP4 artifact back to the app.
5. Add Media3 preview, download/share, and persistent render history.
6. Add an in-app update checker and installer flow.

## Current limitations
The Android app currently validates a selected ZIP locally. It does not yet upload it, dispatch the workflow, show render progress, or preview/download the resulting MP4. The new Remotion workflow can be tested manually in GitHub Actions using a temporary HTTPS ZIP URL, but the Android-to-server connection is not deployed yet.

## Signing and updates
The current CI artifact is a debug APK. Before public release/update distribution, create one permanent private release keystore and store it in GitHub Actions secrets. Never commit the keystore or passwords. All later releases must use the same keystore, alias and application ID. A debug APK cannot be used as the permanent update signature.
