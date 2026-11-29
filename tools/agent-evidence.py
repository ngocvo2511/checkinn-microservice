#!/usr/bin/env python3
"""Verify/restore archived Agent evidence without executing evaluation scripts."""

import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import stat
import zipfile


MANIFEST = Path(__file__).resolve().parents[1] / "Docs/ai-agent/archive/2026-11-29.manifest.json"


def verified_files(archive, manifest):
    """Validate the complete archive before returning any bytes for restoration."""
    archive = Path(archive)
    if archive.stat().st_size != manifest["archive"]["bytes"]:
        raise ValueError("Archive size differs from the committed manifest")
    if hashlib.sha256(archive.read_bytes()).hexdigest() != manifest["archive"]["sha256"]:
        raise ValueError("Archive SHA-256 differs from the committed manifest")
    expected = {row["path"]: row for row in manifest["files"]}
    if len(expected) != len(manifest["files"]):
        raise ValueError("Duplicate manifest paths")
    with zipfile.ZipFile(archive) as bundle:
        names = bundle.namelist()
        if len(names) != len(set(names)) or set(names) != set(expected):
            raise ValueError("Archive members differ from the committed manifest")
        result = {}
        for info in bundle.infolist():
            name = info.filename
            path = PurePosixPath(name)
            if (path.is_absolute() or ".." in path.parts or "\\" in name or ":" in name
                    or not name.startswith("Docs/ai-agent/") or str(path) != name
                    or info.is_dir() or stat.S_ISLNK(info.external_attr >> 16)):
                raise ValueError("Unsafe archive path")
            row = expected[name]
            if info.file_size != row["bytes"]:
                raise ValueError("Member size differs from the committed manifest")
            content = bundle.read(info)
            if hashlib.sha256(content).hexdigest() != row["sha256"]:
                raise ValueError("Member SHA-256 differs from the committed manifest")
            result[name] = content
        return result


def restore(files, destination):
    destination = Path(destination).resolve()
    targets = []
    # Preflight every target so an existing conflicting file prevents all writes.
    for name, content in files.items():
        target = destination.joinpath(*PurePosixPath(name).parts).resolve()
        if not target.is_relative_to(destination):
            raise ValueError("Restore target escapes the destination")
        if target.exists():
            if not target.is_file() or target.read_bytes() != content:
                raise ValueError("Restore would overwrite a different existing file: " + name)
        else:
            targets.append((target, content))
    for target, content in targets:
        target.parent.mkdir(parents=True, exist_ok=True)
        with target.open("xb") as output:
            output.write(content)
    return len(targets)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("verify", "restore"))
    parser.add_argument("archive", type=Path)
    parser.add_argument("--destination", type=Path, default=Path(".local/agent-evidence/restored"))
    args = parser.parse_args()
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    files = verified_files(args.archive, manifest)
    print(f"Verified archive and {len(files)} member SHA-256 digests")
    if args.action == "restore":
        count = restore(files, args.destination)
        print(f"Restored {count} files beneath {args.destination.resolve()}; no scripts executed")


if __name__ == "__main__":
    main()
