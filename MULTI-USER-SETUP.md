# Next Cut Multi-User Setup

## Access model

Next Cut currently supports an **invite-only GitHub collaborator model**. It is not an open public-signup service.

Each person must:
1. Have a GitHub account.
2. Be invited to `erivobd/ai-voice-editor` with **Write** access by the repository owner.
3. Open Next Cut, connect their own GitHub account through Device Authorization, and approve the requested `read:user` and `public_repo` scopes.

The app checks the signed-in account and repository write permission before accepting an upload. A shared privileged token is not embedded in the distributed APK. The `STUDIO_TOKEN` repository secret is not copied into the APK.

## Isolation in the app

- Source-release and render-release tags include the authenticated GitHub login and unique render ID.
- The Projects screen lists only releases belonging to the signed-in account.
- Individual delete and Delete All verify the release owner prefix before deleting.
- The render workflow verifies the manifest owner against the authenticated GitHub submitter.
- Each account gets its own Actions concurrency group. The five-runner matrix remains five runners per active render.

## Important privacy and capacity limits

The repository is public. Therefore GitHub Release assets (including uploaded source ZIPs and rendered MP4s) are publicly downloadable to anyone who knows or discovers their URLs. The app filters projects by account, but this is **not private storage**.

For a public app with private user projects, account signup, stronger authorization, quotas, and a truly global five-runner queue, Next Cut needs a trusted backend plus private object storage and a server-side job database. The current GitHub collaborator model is suitable for a small invited team, not unrestricted public distribution.

GitHub Actions concurrency allows one active workflow and one pending workflow per concurrency group. Keep one submitted render per GitHub account at a time to avoid replacing a pending run.
