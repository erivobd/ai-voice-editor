# Next Cut Email + Password Authentication

## Implemented in this branch

- Firebase Email/Password account registration.
- Verification email is sent after registration.
- The app keeps unverified accounts on the verification screen.
- Sign-in checks the server-side email verification state before opening the studio.
- Resend verification email, password reset, and sign-out.
- Existing studio UI is shown only after a verified account is signed in.

Firebase Android client configuration (API key, app ID, and project ID) is included as public application configuration. It is not a service-account credential, private signing key, or GitHub token. Never put Firebase Admin SDK service-account credentials in the APK.

## Required Firebase Console setup

1. Open https://console.firebase.google.com/ and select project `next-cut-b1d21`.
2. Open Authentication -> Sign-in method.
3. Enable **Email/Password**.
4. Review the verification and password-reset email templates.
5. Confirm the Android app is registered with package name `com.erivo.motionstudio`.

The Android build no longer depends on Firebase repository secrets. The Firebase client config is compiled into the app as public client configuration.

## Important scope and security limitation

This branch implements account identity and the verified-email app gate. It does **not** yet implement private multi-user rendering or per-user render history.

Before claiming full multi-user data isolation, a trusted backend must verify each Firebase ID token using Firebase Admin SDK, derive the UID from the verified token (never trust a client-supplied UID), and scope every render job, artifact, preview, and delete operation to that UID. GitHub credentials must remain only in backend secrets. Public GitHub Releases are not private storage and must not be used for private user artifacts.

Real-world email delivery and sign-in still require enabling Email/Password in the Firebase Console and testing the APK on a device.
