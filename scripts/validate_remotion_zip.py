#!/usr/bin/env python3
"""Validate and safely extract a Next Cut Remotion project ZIP."""
import json, os, pathlib, shutil, sys, zipfile

MAX_ARCHIVE = 500 * 1024 * 1024
MAX_FILES = 15000
MAX_UNPACKED = 2 * 1024 * 1024 * 1024

def fail(message):
    print(f"::error::{message}")
    raise SystemExit(1)

def main():
    if len(sys.argv) != 3:
        fail("Usage: validate_remotion_zip.py INPUT.zip OUTPUT_DIR")
    archive = pathlib.Path(sys.argv[1])
    output = pathlib.Path(sys.argv[2]).resolve()
    if not archive.is_file() or archive.stat().st_size == 0:
        fail("Project ZIP is missing or empty.")
    if archive.stat().st_size > MAX_ARCHIVE:
        fail("ZIP exceeds the 500 MB limit.")
    if output.exists():
        shutil.rmtree(output)
    output.mkdir(parents=True)

    total = 0
    names = []
    try:
        with zipfile.ZipFile(archive) as zf:
            entries = zf.infolist()
            if not entries or len(entries) > MAX_FILES:
                fail("ZIP must contain between 1 and 15,000 entries.")
            for info in entries:
                name = info.filename.replace(chr(92), "/")
                path = pathlib.PurePosixPath(name)
                mode = (info.external_attr >> 16) & 0o170000
                if path.is_absolute() or ".." in path.parts or mode == 0o120000:
                    fail(f"Unsafe ZIP entry rejected: {name}")
                total += max(info.file_size, 0)
                if total > MAX_UNPACKED:
                    fail("Unpacked project exceeds the 2 GB limit.")
                names.append(name)
            # Accept either a project at ZIP root or one top-level folder.
            roots = {pathlib.PurePosixPath(n).parts[0] for n in names if pathlib.PurePosixPath(n).parts}
            zf.extractall(output)
    except (zipfile.BadZipFile, OSError, RuntimeError) as exc:
        fail(f"Cannot read project ZIP: {exc}")

    # Locate the project root without guessing based on arbitrary filenames.
    candidates = [output]
    children = [p for p in output.iterdir() if p.is_dir()]
    if len(children) == 1 and not (output / "package.json").exists():
        candidates.append(children[0])
    project = next((p for p in candidates if (p / "package.json").is_file() and (p / "next-cut.project.json").is_file()), None)
    if project is None:
        fail("ZIP must contain package.json and next-cut.project.json at its project root.")
    try:
        package = json.loads((project / "package.json").read_text(encoding="utf-8"))
        contract = json.loads((project / "next-cut.project.json").read_text(encoding="utf-8"))
    except Exception as exc:
        fail(f"Invalid project JSON: {exc}")
    deps = {**package.get("dependencies", {}), **package.get("devDependencies", {})}
    required = ("remotion", "@remotion/cli", "@remotion/bundler", "@remotion/renderer")
    missing = [name for name in required if name not in deps]
    if missing:
        fail("package.json must include Remotion CLI, bundler, and renderer dependencies. Missing: " + ", ".join(missing))
    entry = contract.get("entryPoint")
    comp = contract.get("compositionId")
    if not isinstance(entry, str) or not isinstance(comp, str) or not entry or not comp:
        fail("next-cut.project.json needs string entryPoint and compositionId values.")
    entry_path = (project / entry).resolve()
    if project.resolve() not in entry_path.parents or not entry_path.is_file():
        fail("Configured entryPoint does not exist inside the project.")
    output_name = contract.get("output", "next-cut.mp4")
    if not isinstance(output_name, str) or pathlib.PurePosixPath(output_name).name != output_name or not output_name.lower().endswith(".mp4"):
        fail("Output must be a simple MP4 filename.")
    with open(os.environ.get("NEXTCUT_PROJECT_INFO", "/tmp/nextcut-project-info"), "w", encoding="utf-8") as f:
        json.dump({"projectRoot": str(project), "entryPoint": entry, "compositionId": comp, "output": output_name}, f)
    print(f"Validated {len(names)} ZIP entries. Project root: {project}")
    print(f"Composition: {comp}; entry point: {entry}; output: {output_name}")

if __name__ == "__main__":
    main()
