# Next Cut Remotion ZIP format

A ZIP submitted to the Remotion render workflow must contain one project root with:

- `package.json` including `remotion` and `@remotion/cli` dependencies
- a lock file (`package-lock.json` recommended)
- the Remotion entry point and all imported source/media files
- `next-cut.project.json`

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
