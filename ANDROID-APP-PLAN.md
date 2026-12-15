# Next Cut Android

Native Kotlin + Jetpack Compose Android application.

## Implemented
- App display name: Next Cut
- Stable application ID: com.erivo.motionstudio
- Material 3 Compose interface
- Bengali / English language toggle
- Light / dark theme toggle, persisted with DataStore
- Rounded pill-shaped bottom navigation
- ZIP document picker with persistent read permission where supported
- ZIP integrity and safety checks: invalid paths, entry count, archive size, Remotion package.json and source/composition presence
- GitHub Actions debug APK build

## Remaining integration
1. Secure authenticated upload gateway. GitHub credentials must remain on the server, never in the APK.
2. Upload ZIP in resumable 20 MB chunks using WorkManager and foreground notifications.
3. Trigger the Remotion render workflow and poll job status.
4. Retrieve MP4 artifact, preview it with Media3, and download/share it.
5. Persist render history and retry failed network transfers.
6. In-app update checker and installer flow.

## Render contract warning
The repository's current workflow is an FFmpeg scene-plan renderer and is not yet the Remotion ZIP renderer. The ZIP upload UI intentionally keeps Upload & Render disabled until a secure gateway and the matching Remotion workflow are implemented and configured.

## Signing and updates
The current CI artifact is a debug APK. Before release/update distribution, create one permanent private release keystore and store it in GitHub Actions secrets. Never commit the keystore or passwords. All later releases must use the same keystore, alias and application ID. A debug APK cannot be used as the permanent update signature.
