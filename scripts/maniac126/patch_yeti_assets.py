#!/usr/bin/env python3
"""Apply the 1.0.126 Yeti sword geometry, hand transforms and icy texture palette."""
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


def icy_recolor(data: bytes) -> bytes:
    image = Image.open(BytesIO(data)).convert("RGBA")
    pixels = image.load()
    for y in range(image.height):
        for x in range(image.width):
            r, g, b, a = pixels[x, y]
            if a == 0:
                continue
            hue, saturation, value = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
            # Lift only dark blue/cyan pixels. Bright ice highlights remain exact.
            if 0.48 <= hue <= 0.69 and value < 0.55:
                value = max(value, 0.52)
                saturation = max(saturation, 0.76)
                nr, ng, nb = colorsys.hsv_to_rgb(hue, saturation, value)
                pixels[x, y] = (round(nr * 255), round(ng * 255), round(nb * 255), a)
    output = BytesIO()
    image.save(output, format="PNG", optimize=False)
    return output.getvalue()


def patch_model(data: bytes) -> bytes:
    model = json.loads(data.decode("utf-8"))

    # Narrow blade elements only (blade body, edge ridges and crystal tip).
    # The crossguard, handle and pommel remain the same dimensions.
    elements = model.get("elements", [])
    for index, element in enumerate(elements):
        if index > 7:
            continue
        frm = element.get("from")
        to = element.get("to")
        if not isinstance(frm, list) or not isinstance(to, list) or len(frm) != 3 or len(to) != 3:
            continue
        center_x = 8.0
        center_z = 8.0
        for key, center, factor in ((0, center_x, 0.92), (2, center_z, 0.90)):
            frm[key] = round(center + (frm[key] - center) * factor, 3)
            to[key] = round(center + (to[key] - center) * factor, 3)

    # Vanilla 1.20.1 sword grip transforms for natural first- and third-person holding.
    model["display"] = {
        "thirdperson_righthand": {
            "rotation": [0, -90, 55],
            "translation": [0, 4, 0],
            "scale": [0.85, 0.85, 0.85]
        },
        "thirdperson_lefthand": {
            "rotation": [0, 90, -55],
            "translation": [0, 4, 0],
            "scale": [0.85, 0.85, 0.85]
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
            "scale": [0.85, 0.85, 0.85]
        }
    }
    return (json.dumps(model, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("Usage: patch_yeti_assets.py <mani ac.jar>")
    jar_path = Path(sys.argv[1])
    if not jar_path.is_file():
        raise SystemExit(f"JAR not found: {jar_path}")

    fd, temp_name = tempfile.mkstemp(suffix=".jar", dir=str(jar_path.parent))
    os.close(fd)
    temp_path = Path(temp_name)
    changed = set()

    try:
        with zipfile.ZipFile(jar_path, "r") as source, zipfile.ZipFile(temp_path, "w") as target:
            for info in source.infolist():
                data = source.read(info.filename)
                if info.filename == MODEL:
                    data = patch_model(data)
                    changed.add(info.filename)
                elif info.filename in TEXTURES:
                    data = icy_recolor(data)
                    changed.add(info.filename)
                target.writestr(info, data)

        missing = ({MODEL} | TEXTURES) - changed
        if missing:
            raise SystemExit("Missing Yeti sword resources: " + ", ".join(sorted(missing)))
        with zipfile.ZipFile(temp_path, "r") as check:
            bad = check.testzip()
            if bad:
                raise SystemExit(f"Bad ZIP entry after sword patch: {bad}")
            model = json.loads(check.read(MODEL).decode("utf-8"))
            transforms = model.get("display", {})
            if transforms.get("thirdperson_righthand", {}).get("translation") != [0, 4, 0]:
                raise SystemExit("Vanilla third-person sword transform did not apply.")
            if transforms.get("firstperson_righthand", {}).get("scale") != [0.68, 0.68, 0.68]:
                raise SystemExit("Vanilla first-person sword transform did not apply.")

        os.replace(temp_path, jar_path)
        print("PASS: Yeti sword blade narrowed; standard hand transforms; dark UV textures lifted to icicle-blue.")
        print("Updated resources:")
        for name in sorted(changed):
            print(" - " + name)
    finally:
        if temp_path.exists():
            temp_path.unlink()


if __name__ == "__main__":
    main()
