#!/usr/bin/env python3
"""Straighten only the Yeti sword's in-hand display rotation."""
from __future__ import annotations

import json
import os
import re
import sys
import tempfile
import zipfile
from pathlib import Path

MODEL = "assets/maniacgamemod/models/item/yeti_sword.json"
META = "META-INF/mods.toml"
EXPECTED_BASE_VERSION = "1.0.139"
NEW_VERSION = "1.0.140"

ROTATIONS = {
    "thirdperson_righthand": [0, -90, 0],
    "thirdperson_lefthand": [0, 90, 0],
    "firstperson_righthand": [0, -90, 0],
    "firstperson_lefthand": [0, 90, 0],
}


def rewrite_model(raw: bytes) -> bytes:
    model = json.loads(raw.decode("utf-8"))
    if len(model.get("elements", [])) != 20:
        raise SystemExit("Unexpected Yeti sword geometry; expected exactly 20 elements.")

    display = model.get("display")
    if not isinstance(display, dict):
        raise SystemExit("Yeti sword model has no display transforms.")

    original = {}
    for context, rotation in ROTATIONS.items():
        transform = display.get(context)
        if not isinstance(transform, dict):
            raise SystemExit(f"Missing display transform: {context}")
        old_rotation = transform.get("rotation")
        if not isinstance(old_rotation, list) or len(old_rotation) != 3:
            raise SystemExit(f"Invalid rotation for {context}: {old_rotation!r}")
        original[context] = {
            "translation": transform.get("translation"),
            "scale": transform.get("scale"),
        }
        # Keep yaw/pitch, grip translation, and size; remove only the roll/tilt.
        transform["rotation"] = rotation

    rewritten = (json.dumps(model, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    checked = json.loads(rewritten.decode("utf-8"))
    for context, expected in ROTATIONS.items():
        actual = checked["display"][context]
        if actual["rotation"] != expected:
            raise SystemExit(f"Wrong final rotation for {context}: {actual['rotation']}")
        if actual.get("translation") != original[context]["translation"]:
            raise SystemExit(f"Grip position changed unexpectedly for {context}")
        if actual.get("scale") != original[context]["scale"]:
            raise SystemExit(f"Scale changed unexpectedly for {context}")
    return rewritten


def patch_jar(jar_path: Path) -> None:
    if not jar_path.is_file():
        raise SystemExit(f"JAR not found: {jar_path}")

    fd, temp_name = tempfile.mkstemp(suffix=".jar", dir=str(jar_path.parent))
    os.close(fd)
    temp_path = Path(temp_name)
    changed: set[str] = set()

    try:
        with zipfile.ZipFile(jar_path, "r") as source:
            with zipfile.ZipFile(temp_path, "w") as target:
                for info in source.infolist():
                    data = source.read(info.filename)
                    if info.filename == MODEL:
                        data = rewrite_model(data)
                        changed.add(info.filename)
                    elif info.filename == META:
                        text = data.decode("utf-8")
                        old = f'version="{EXPECTED_BASE_VERSION}"'
                        new = f'version="{NEW_VERSION}"'
                        if old not in text:
                            raise SystemExit("Unexpected base mods.toml version.")
                        data = text.replace(old, new, 1).encode("utf-8")
                        changed.add(info.filename)
                    target.writestr(info, data)

            if changed != {MODEL, META}:
                raise SystemExit("Unexpected changed entries: " + ", ".join(sorted(changed)))

        with zipfile.ZipFile(jar_path, "r") as before, zipfile.ZipFile(temp_path, "r") as after:
            if before.testzip() or after.testzip():
                raise SystemExit("JAR integrity check failed.")
            if set(before.namelist()) != set(after.namelist()):
                raise SystemExit("JAR entry list changed unexpectedly.")

            for name in before.namelist():
                if name not in {MODEL, META} and before.read(name) != after.read(name):
                    raise SystemExit(f"Non-visual JAR entry changed: {name}")

            meta = after.read(META).decode("utf-8")
            if f'version="{NEW_VERSION}"' not in meta:
                raise SystemExit("Output mod version mismatch.")

            model = json.loads(after.read(MODEL).decode("utf-8"))
            for context, rotation in ROTATIONS.items():
                actual = model["display"][context]["rotation"]
                if actual != rotation:
                    raise SystemExit(f"Final transform mismatch in {context}: {actual}")
            if len(model.get("elements", [])) != 20:
                raise SystemExit("Yeti sword geometry was modified.")

        os.replace(temp_path, jar_path)
        print("PASS: only yeti_sword.json and mods.toml changed.")
        print("PASS: all classes, gameplay code, resources, item stats, and other JAR entries are byte-for-byte unchanged.")
        print("PASS: all four hand rotations are straightened; grip offsets, scales, and 20 geometry elements are preserved.")
    finally:
        if temp_path.exists():
            temp_path.unlink()


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("Usage: patch_yeti_hand_pose.py <maniac.jar>")
    patch_jar(Path(sys.argv[1]))


if __name__ == "__main__":
    main()
