# ERIVO Motion Studio Android

Native Kotlin + Jetpack Compose app scaffold.

## Included in this first Android milestone
- Material 3 Compose UI
- Bengali / English in-app language switch
- Light / dark theme switch
- Rounded bottom navigation
- ZIP document picker
- Android APK GitHub Actions build

## Planned integration milestones
1. Secure ZIP upload endpoint and GitHub Actions dispatch.
2. WorkManager foreground upload with retry/resume and persistent notifications.
3. Render status polling and MP4 artifact delivery.
4. Media3 in-app streaming preview before download.
5. Release update checker and same-key signed APK installation.

## Signing
Do not publish a release build until a permanent private signing keystore has been created and stored securely in GitHub Actions secrets. Never commit the keystore or passwords to this repository. Every future update must use the exact same keystore and alias. The current workflow creates a debug APK for installation/testing only; debug builds are not suitable for stable in-place app updates.
