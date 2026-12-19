# Next Cut Email + Password Authentication

This branch starts the replacement for GitHub Device Login with Firebase Authentication.

## User experience target

- Email address is mandatory for registration.
- Password is mandatory (minimum 8 characters).
- New accounts receive an email verification link.
- Unverified accounts cannot sign in to the app.
- Password reset is sent to the registered email.
- GitHub is not the user's identity provider. GitHub Actions remains a private rendering implementation detail.

## Firebase project setup required before a working APK can be built

1. Create a Firebase project at https://console.firebase.google.com/.
2. Add an Android app with package name `com.erivo.motionstudio`.
3. In Authentication -> Sign-in method, enable **Email/Password**.
4. In Authentication -> Templates, configure the verification and password-reset email templates.
5. Copy the Firebase Web API key, Android App ID (`1:...:android:...`) and Project ID.
6. Add these GitHub Actions repository secrets:
   - `FIREBASE_API_KEY`
   - `FIREBASE_APP_ID`
   - `FIREBASE_PROJECT_ID`

The APK build uses these values as build-time Firebase client configuration. They are not GitHub personal access tokens or admin credentials. Never put a Firebase service-account JSON or Admin SDK private key in the APK.

## Important implementation status

This commit adds the Firebase Auth SDK, build-time configuration fields, and the email authentication service (register, verification email, verified sign-in, password reset, sign-out).

**Not yet complete:** the Compose login/register screens are not wired into MainActivity; GitHub Device Login has not yet been removed from the visible Settings flow; the Render Manager still needs a trusted server-side identity/authorization layer. Do not distribute this branch as a completed multi-user release.

## Required multi-user security architecture

Firebase ID tokens must be sent to a trusted backend. The backend must verify each token with Firebase Admin SDK and derive the UID from the verified token (never accept a client-provided owner ID). Every render job, release record, preview URL, and delete operation must be scoped to that UID. GitHub credentials must remain only in backend secrets. The current public GitHub Releases storage is not private and must be replaced with private object storage before promising user-to-user privacy.
