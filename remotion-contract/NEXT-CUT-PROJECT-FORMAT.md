# Next Cut Remotion ZIP format

A ZIP submitted to the Remotion render workflow must contain one project root with:

- `package.json` including `remotion`, `@remotion/cli`, `@remotion/bundler`, and `@remotion/renderer`
- a lock file (`package-lock.json` recommended)
- the Remotion entry point and all imported source/media files
- `next-cut.project.json` (recommended, but optional)

If `next-cut.project.json` is absent, Next Cut automatically detects a standard entry point (`src/index.ts`, `src/index.tsx`, `src/index.js`, or the equivalent at the project root) and reads the first registered `<Composition id="…">` from the TypeScript/JavaScript source. The project is rejected if either value cannot be identified safely.

Example contract:

```json
{
  "entryPoint": "src/index.ts",
  "compositionId": "Main",
  "output": "next-cut.mp4"
}
```

The `entryPoint` must exist inside the project root. `compositionId` must exactly match a composition registered by the Remotion project. The output must be a simple MP4 filename.

The ZIP may contain the project directly at its root or inside one top-level folder. Limits: 500 MB compressed, 15,000 entries, 2 GB uncompressed. Absolute paths, parent-directory traversal, and symbolic links are rejected.

## Start a test render

1. Upload the ZIP to a temporary HTTPS file URL that does not require interactive login.
2. Open GitHub Actions → **Next Cut Remotion ZIP Render** → **Run workflow**.
3. Paste the temporary HTTPS URL and run it.
4. Download the `next-cut-mp4-…` artifact from that run.

This workflow is the first rendering integration layer. The Android app still needs a secure upload gateway to send files, dispatch this workflow, track its run, and retrieve its artifact. Do not put a GitHub token in the APK.


## GitHub-only app upload protocol

The Next Cut Android client will upload the ZIP as 20 MiB numbered parts under:

`.nextcut/jobs/<job-id>/chunk-000.part`

The final part is followed by a `job.json` manifest containing `chunkCount` and the ZIP SHA-256. The manifest is committed last. The push path filter watches only `job.json`, so rendering cannot start while parts are still uploading.

The app must use a fine-grained GitHub token authorized by the repository owner, with repository **Contents: Read and write** and **Actions: Read** permissions. The app must store it encrypted with Android Keystore, never log it, and never include it in source code or APK constants. The workflow uses GitHub Actions' own temporary token to render and upload the MP4 artifact.
