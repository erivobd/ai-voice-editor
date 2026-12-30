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

    # Locate the project root. A single enclosing folder is accepted.
    candidates = [output]
    children = [p for p in output.iterdir() if p.is_dir()]
    if len(children) == 1 and not (output / "package.json").exists():
        candidates.append(children[0])
    project = next((p for p in candidates if (p / "package.json").is_file()), None)
    if project is None:
        fail("ZIP must contain package.json at its project root.")
    try:
        package = json.loads((project / "package.json").read_text(encoding="utf-8"))
    except Exception as exc:
        fail(f"Invalid package.json: {exc}")
    dependencies = package.setdefault("dependencies", {})
    dev_dependencies = package.setdefault("devDependencies", {})
    if not isinstance(dependencies, dict) or not isinstance(dev_dependencies, dict):
        fail("package.json dependencies and devDependencies must be JSON objects.")
    deps = {**dependencies, **dev_dependencies}
    if "remotion" not in deps or "@remotion/cli" not in deps:
        fail("package.json must include both remotion and @remotion/cli.")

    # The five-runner mux uses combineChunks(), available from Remotion 4.0.279.
    # Normalize the four core packages to a compatible patch release when an
    # uploaded ZIP was generated with an older Remotion version.
    import re
    minimum = (4, 0, 279)
    changed = False
    for name in ("remotion", "@remotion/cli", "@remotion/bundler", "@remotion/renderer"):
        current = deps.get(name)
        if current is None:
            dependencies[name] = "4.0.280"
            changed = True
            continue
        match = re.search(r"(\\d+)\\.(\\d+)\\.(\\d+)", str(current))
        if not match:
            fail(f"Cannot determine a compatible Remotion version for {name}: {current}")
        version = tuple(int(part) for part in match.groups())
        if version < minimum:
            if name in dependencies:
                dependencies[name] = "4.0.280"
            else:
                dev_dependencies[name] = "4.0.280"
            changed = True
    if changed:
        (project / "package.json").write_text(
            json.dumps(package, ensure_ascii=False, indent=2) + "\\n", encoding="utf-8"
        )
        # package-lock.json must be regenerated after dependency normalization.
        lock_path = project / "package-lock.json"
        if lock_path.exists():
            lock_path.unlink()
        print("Normalized Remotion core packages to v4.0.280 for five-runner rendering.")

    config_path = project / "next-cut.project.json"
    if config_path.is_file():
        try:
            contract = json.loads(config_path.read_text(encoding="utf-8"))
        except Exception as exc:
            fail(f"Invalid next-cut.project.json: {exc}")
        entry = contract.get("entryPoint")
        comp = contract.get("compositionId")
        output_name = contract.get("output", "next-cut.mp4")
    else:
        # Gemini-produced Remotion ZIPs often omit the app-specific manifest.
        # Infer the standard entry point and the first registered Composition ID.
        entry_candidates = ("src/index.ts", "src/index.tsx", "src/index.js", "index.ts", "index.tsx", "index.js")
        entry = next((candidate for candidate in entry_candidates if (project / candidate).is_file()), None)
        if not entry:
            fail("No next-cut.project.json was supplied and no standard Remotion entry point was found.")
        import re
        composition_pattern = re.compile(r'<Composition\b[\s\S]{0,1200}?\bid\s*=\s*["\']([^"\']+)["\']')
        comp = None
        scanned_bytes = 0
        source_files = sorted(
            (p for p in project.rglob("*") if p.is_file() and p.suffix.lower() in (".tsx", ".ts", ".jsx", ".js")),
            key=lambda p: (0 if p.name.lower().startswith("root.") else 1, str(p))
        )
        for source in source_files[:1000]:
            try:
                size = source.stat().st_size
                if size > 1024 * 1024 or scanned_bytes + size > 10 * 1024 * 1024:
                    continue
                content = source.read_text(encoding="utf-8", errors="replace")
                scanned_bytes += size
                match = composition_pattern.search(content)
                if match:
                    comp = match.group(1).strip()
                    break
            except OSError:
                continue
        if not comp:
            fail("No next-cut.project.json was supplied and no Composition ID could be detected in the Remotion source.")
        output_name = "next-cut.mp4"
        contract = {"entryPoint": entry, "compositionId": comp, "output": output_name}
        config_path.write_text(json.dumps(contract, indent=2) + "\n", encoding="utf-8")
        print("No next-cut.project.json found; generated one from the detected entry point and Composition ID.")

    if not isinstance(entry, str) or not isinstance(comp, str) or not entry or not comp:
        fail("next-cut.project.json needs string entryPoint and compositionId values.")
    entry_path = (project / entry).resolve()
    if project.resolve() not in entry_path.parents or not entry_path.is_file():
        fail("Configured entryPoint does not exist inside the project.")
    if not isinstance(output_name, str) or pathlib.PurePosixPath(output_name).name != output_name or not output_name.lower().endswith(".mp4"):
        fail("Output must be a simple MP4 filename.")
    with open(os.environ.get("NEXTCUT_PROJECT_INFO", "/tmp/nextcut-project-info"), "w", encoding="utf-8") as f:
        json.dump({"projectRoot": str(project), "entryPoint": entry, "compositionId": comp, "output": output_name}, f)
    print(f"Validated {len(names)} ZIP entries. Project root: {project}")
    print(f"Composition: {comp}; entry point: {entry}; output: {output_name}")

if __name__ == "__main__":
    main()
