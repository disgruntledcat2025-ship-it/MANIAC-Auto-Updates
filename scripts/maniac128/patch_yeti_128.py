#!/usr/bin/env python3
"""Refine the Yeti sword's third-person scale and unify its icy UV palette."""
from __future__ import annotations

import colorsys
import json
import os
import sys
import tempfile
import zipfile
from io import BytesIO
from pathlib import Path
from PIL import Image

MODEL = "assets/maniacgamemod/models/item/yeti_sword.json"
TEXTURES = {
    "assets/maniacgamemod/textures/item/yeti_blade.png",
    "assets/maniacgamemod/textures/item/yeti_edge.png",
    "assets/maniacgamemod/textures/item/yeti_guard.png",
    "assets/maniacgamemod/textures/item/yeti_grip.png",
    "assets/maniacgamemod/textures/item/yeti_crystal.png",
}


def recolor_icy(data: bytes) -> bytes:
    image = Image.open(BytesIO(data)).convert("RGBA")
    px = image.load()

    for y in range(image.height):
        for x in range(image.width):
            r, g, b, a = px[x, y]
            if a == 0:
                continue

            h, s, v = colorsys.rgb_to_hsv(r / 255.0, g / 255.0, b / 255.0)
            # Restrict the transformation to blue/cyan material pixels.
            if 0.47 <= h <= 0.76:
                # Pull all five maps into one colder hue family.
                h = 0.575 + (h - 0.575) * 0.28
                s = max(0.68, min(0.92, s * 1.04))

                # Lift muddy navy areas but keep a visible shadow band and
                # bright edge highlights for the faceted crystal silhouette.
                if v < 0.22:
                    v = 0.25 + v * 0.15
                elif v < 0.56:
                    v = 0.31 + (v - 0.22) * 0.72
                else:
                    v = min(1.0, v * 1.025)

                nr, ng, nb = colorsys.hsv_to_rgb(h, s, v)
                px[x, y] = (round(nr * 255), round(ng * 255), round(nb * 255), a)

    output = BytesIO()
    image.save(output, format="PNG", optimize=False)
    return output.getvalue()


def patch_model(data: bytes) -> bytes:
    model = json.loads(data.decode("utf-8"))
    if len(model.get("elements", [])) != 20:
        raise SystemExit("Unexpected Yeti sword model geometry; expected 20 elements.")

    # Keep standard Minecraft sword rotations and pivot, but reduce the
    # oversized third-person display scale so the blade no longer dominates
    # the Maniac's torso. First-person remains the normal handheld scale.
    model["display"] = {
        "thirdperson_righthand": {
            "rotation": [0, -90, 55],
            "translation": [0, 4, 0],
            "scale": [0.62, 0.62, 0.62]
        },
        "thirdperson_lefthand": {
            "rotation": [0, 90, -55],
            "translation": [0, 4, 0],
            "scale": [0.62, 0.62, 0.62]
        },
        "firstperson_righthand": {
            "rotation": [0, -90, 25],
            "translation": [1.13, 3.2, 1.13],
            "scale": [0.68, 0.68, 0.68]
        },
        "firstperson_lefthand": {
            "rotation": [0, 90, -25],
            "translation": [1.13, 3.2, 1.13],
            "scale": [0.68, 0.68, 0.68]
        },
        "gui": {
            "rotation": [15, -25, 0],
            "translation": [0, 0, 0],
            "scale": [0.95, 0.95, 0.95]
        },
        "ground": {
            "rotation": [0, 0, 0],
            "translation": [0, 2, 0],
            "scale": [0.5, 0.5, 0.5]
        },
        "fixed": {
            "rotation": [0, 180, 0],
            "translation": [0, 0, 0],
            "scale": [0.75, 0.75, 0.75]
        }
    }
    return (json.dumps(model, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("Usage: patch_yeti_128.py <maniac.jar>")
    jar = Path(sys.argv[1])
    fd, temporary = tempfile.mkstemp(suffix=".jar", dir=str(jar.parent))
    os.close(fd)
    temp_path = Path(temporary)
    changed = set()

    try:
        with zipfile.ZipFile(jar) as source, zipfile.ZipFile(temp_path, "w") as target:
            for info in source.infolist():
                data = source.read(info.filename)
                if info.filename == MODEL:
                    data = patch_model(data)
                    changed.add(info.filename)
                elif info.filename in TEXTURES:
                    data = recolor_icy(data)
                    changed.add(info.filename)
                target.writestr(info, data)

        required = {MODEL} | TEXTURES
        missing = required - changed
        if missing:
            raise SystemExit("Missing Yeti resources: " + ", ".join(sorted(missing)))

        with zipfile.ZipFile(temp_path) as check:
            bad = check.testzip()
            if bad:
                raise SystemExit("Bad JAR entry: " + bad)
            model = json.loads(check.read(MODEL).decode("utf-8"))
            right = model["display"]["thirdperson_righthand"]
            left = model["display"]["thirdperson_lefthand"]
            assert right["rotation"] == [0, -90, 55]
            assert left["rotation"] == [0, 90, -55]
            assert right["scale"] == [0.62, 0.62, 0.62]
            assert left["scale"] == [0.62, 0.62, 0.62]
            for name in TEXTURES:
                image = Image.open(BytesIO(check.read(name)))
                assert image.size == (16, 16), (name, image.size)

        os.replace(temp_path, jar)
        print("PASS: Yeti third-person sword reduced to 0.62 scale; five UV maps unified into a brighter ice-blue palette.")
    finally:
        if temp_path.exists():
            temp_path.unlink()


if __name__ == "__main__":
    main()
