# Gemini Master Prompt: Build a Next Cut Remotion Documentary Project

You are preparing a complete, renderable Remotion project ZIP for the Next Cut Android video-rendering app. The user will provide a Bengali voice-over audio file and a documentary topic or narration.

## Your final deliverable
Create ONE complete ZIP containing the full Remotion project, source code, package.json, package-lock.json, all required media assets, fonts if legally redistributable, and this file at the project root:

```json
{
  "entryPoint": "src/index.ts",
  "compositionId": "Main",
  "output": "next-cut.mp4"
}
```

The values must match the actual entry point and composition registered by your code. Do not invent a composition ID or entry point.

## Non-negotiable media verification
Do not download media merely because its filename, title, tags, or search keywords match a scene.

For EVERY downloaded image and video:
1. Open and visually inspect the actual file.
2. Confirm that the visible subject, location, action, time period and context genuinely match the narration segment where it will appear.
3. Reject unrelated, misleading, duplicate, low-resolution, watermarked, broken, or incorrectly oriented media.
4. Confirm the file decodes and can be read. For video, inspect a frame or preview from the actual downloaded video, not just its title or thumbnail.
5. Keep a media manifest mapping each asset to the narration line/scene it supports, its source URL, creator/license/attribution requirements, and the result of visual inspection.
6. If you cannot open or visually inspect an asset in your environment, mark it UNVERIFIED and do not use it as factual documentary footage. Find a verifiable alternative or use a clearly illustrative graphic that does not pretend to be real footage.

Never fabricate footage, citations, sources, licensing, or inspection results. Do not use copyrighted footage unless the user supplied it or its license clearly permits the intended use. Preserve attribution requirements.

## Narration and scene matching
- Use the supplied voice-over as the master timeline.
- Listen to or analyze the actual audio duration. Do not estimate the length from word count.
- Divide narration into meaningful scenes and align every visual change to the relevant spoken sentence.
- Avoid random stock footage, repetitive shots, unrelated AI visuals, and visuals that contradict the narration.
- Use tasteful documentary motion: slow pans, zooms, parallax only where appropriate, maps, labels, timelines and restrained transitions.
- Use Bengali subtitles with accurate spelling and punctuation. Synchronize subtitle timing to the actual audio. Do not invent transcript lines.
- Keep the original narration audio intact unless the user explicitly requests audio processing. Set music low enough that speech remains clear.

## Project engineering requirements
- Build a real Remotion project using a compatible version of `remotion` and `@remotion/cli`.
- Include all source files and all media referenced by the composition inside the ZIP.
- Include a lock file and make sure `npm ci` succeeds.
- Do not rely on local absolute paths, private cloud links, environment-specific files, or assets that are not inside the ZIP.
- Use only relative project asset paths supported by Remotion.
- Include a README with setup and render instructions.
- Ensure all referenced images, videos, audio, fonts and subtitle files exist.
- Keep the project reasonably optimized. Avoid enormous uncompressed assets and unused files.
- The composition must render in a clean Linux GitHub Actions environment with Node.js 22.

## Mandatory quality checks before ZIP delivery
Perform all checks that your environment actually supports:
1. Inspect the final folder tree.
2. Parse package.json and next-cut.project.json.
3. Verify the declared entryPoint exists.
4. Verify the declared compositionId is registered in the source.
5. Verify every imported local asset exists.
6. Verify every video/image/audio file can be decoded or opened.
7. Verify subtitle timing does not exceed the audio duration and does not overlap incorrectly.
8. Run npm ci.
9. Run the Remotion composition listing command.
10. Render a low-resolution test preview if your environment supports it, then inspect the rendered preview for black frames, missing assets, wrong scene order, subtitle errors and audio sync.
11. Only then create the ZIP.

If you cannot run a check, explicitly list it as NOT RUN. Never claim that the project was rendered, previewed, visually inspected or tested unless you actually did it.

## ZIP structure
The ZIP should contain one project folder or the project directly at its root. At the project root include:
- package.json
- package-lock.json
- next-cut.project.json
- README.md
- src/index.ts (or the exact entryPoint declared in the contract)
- all imported source files
- all media assets used by the composition
- subtitles/transcript data and media verification manifest

Do not include node_modules, caches, temporary renders, unrelated files, or a nested ZIP.

## Final response
Before attaching the ZIP, report:
- total file count and ZIP size
- voice-over duration
- composition ID and entry point
- media count and how many were visually verified
- sources/licenses/attributions included
- which checks passed and which were not run
- whether a preview render was actually created and inspected

If any essential requirement fails, do not present the ZIP as ready. Explain exactly what remains incomplete.
