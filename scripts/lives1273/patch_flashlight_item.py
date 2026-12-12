#!/usr/bin/env python3
"""Give the charging flashlight a compact 3D model and a unified icy-blue UV texture."""
from __future__ import annotations

import json
import os
import sys
import tempfile
import zipfile
from pathlib import Path
from io import BytesIO
from PIL import Image, ImageDraw

MODEL = "assets/maniaclives/models/item/flashlight.json"
TEXTURE = "assets/maniaclives/textures/item/flashlight.png"


def make_texture() -> Image.Image:
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = image.load()

    side = [
        (164, 237, 255, 255),  # sharp ice highlight
        (79, 190, 231, 255),
        (40, 126, 179, 255),
        (19, 75, 120, 255),    # deep shadow band
        (34, 105, 153, 255),
        (113, 213, 246, 255),
    ]

    # Six-pixel side strip used on all four faces of the main barrel.
    for y in range(12):
        for x in range(6):
            if y in (0, 11):
                color = (12, 45, 76, 255) if x in (2, 3) else (82, 177, 220, 255)
            elif y in (3, 8):
                color = side[x]
            else:
                color = side[x]
            if x == 2 and y in (4, 5, 6, 7):
                color = (27, 91, 142, 255)
            px[x, y] = color

    # Top glass lens and icy reflection.
    for y in range(6):
        for x in range(6, 12):
            dist = abs(x - 8.5) + abs(y - 2.0)
            if dist < 1.7:
                color = (233, 251, 255, 255)
            elif dist < 3.2:
                color = (126, 220, 250, 255)
            elif dist < 4.7:
                color = (44, 133, 190, 255)
            else:
                color = (13, 49, 82, 255)
            px[x, y] = color

    # Bottom cap: a dark metal ring with two cyan grooves.
    for y in range(6, 12):
        for x in range(6, 12):
            if y in (6, 11) or x in (6, 11):
                color = (15, 53, 87, 255)
            elif y in (8, 9):
                color = (89, 191, 229, 255)
            else:
                color = (31, 91, 137, 255)
            px[x, y] = color

    # Side rails / narrow highlights for coherent pixel shading.
    rail = [
        (189, 244, 255, 255),
        (81, 181, 224, 255),
        (20, 75, 120, 255),
        (99, 207, 244, 255),
    ]
    for y in range(12):
        for x in range(12, 16):
            px[x, y] = rail[x - 12]
            if y in (0, 1, 10, 11):
                px[x, y] = (17, 61, 97, 255)

    # Lens strip and tiny specular highlights.
    for y in range(12, 16):
        for x in range(6):
            px[x, y] = (
                (228, 250, 255, 255) if x == 2
                else (100, 204, 240, 255) if x in (1, 3)
                else (31, 102, 151, 255)
            )

    # A small blue status indicator and the lower grip texture.
    for y in range(12, 16):
        for x in range(6, 12):
            px[x, y] = (20, 66, 102, 255) if x in (6, 11) else (50, 132, 180, 255)
    px[8, 13] = (229, 251, 255, 255)
    px[8, 14] = (103, 218, 251, 255)
    px[8, 15] = (18, 68, 108, 255)

    # Four rivets / dark contact details.
    for x, y in ((12, 12), (15, 12), (12, 15), (15, 15)):
        px[x, y] = (9, 31, 52, 255)

    return image


def flashlight_model() -> dict:
    texture = "#flashlight"
    model = {
        "credit": "MANIAC icy flashlight — custom item model",
        "textures": {
            "flashlight": "maniaclives:item/flashlight",
            "particle": "maniaclives:item/flashlight"
        },
        "elements": [
            {
                "from": [5, 1, 5], "to": [11, 13, 11],
                "faces": {
                    "down": {"uv": [6, 6, 12, 12], "texture": texture},
                    "up": {"uv": [6, 0, 12, 6], "texture": texture},
                    "north": {"uv": [0, 0, 6, 12], "texture": texture},
                    "south": {"uv": [0, 0, 6, 12], "texture": texture},
                    "west": {"uv": [0, 0, 6, 12], "texture": texture},
                    "east": {"uv": [0, 0, 6, 12], "texture": texture}
                }
            },
            {
                "from": [4, 12, 4], "to": [12, 15, 12],
                "faces": {
                    "down": {"uv": [6, 6, 12, 12], "texture": texture},
                    "up": {"uv": [6, 0, 12, 6], "texture": texture},
                    "north": {"uv": [12, 0, 16, 3], "texture": texture},
                    "south": {"uv": [12, 0, 16, 3], "texture": texture},
                    "west": {"uv": [12, 0, 16, 3], "texture": texture},
                    "east": {"uv": [12, 0, 16, 3], "texture": texture}
                }
            },
            {
                "from": [4.7, 0, 4.7], "to": [11.3, 2, 11.3],
                "faces": {
                    "down": {"uv": [6, 6, 12, 12], "texture": texture},
                    "up": {"uv": [6, 6, 12, 12], "texture": texture},
                    "north": {"uv": [12, 9, 16, 11], "texture": texture},
                    "south": {"uv": [12, 9, 16, 11], "texture": texture},
                    "west": {"uv": [12, 9, 16, 11], "texture": texture},
                    "east": {"uv": [12, 9, 16, 11], "texture": texture}
                }
            },
            {
                "from": [6.4, 4, 4.65], "to": [9.6, 11, 5.15],
                "faces": {
                    "north": {"uv": [0, 12, 4, 16], "texture": texture},
                    "south": {"uv": [0, 12, 4, 16], "texture": texture},
                    "west": {"uv": [0, 12, 4, 16], "texture": texture},
                    "east": {"uv": [0, 12, 4, 16], "texture": texture},
                    "up": {"uv": [6, 0, 12, 6], "texture": texture},
                    "down": {"uv": [6, 6, 12, 12], "texture": texture}
                }
            },
            {
                "from": [4.55, 2, 5.2], "to": [5.05, 12, 10.8],
                "faces": {
                    "north": {"uv": [12, 0, 13, 10], "texture": texture},
                    "south": {"uv": [12, 0, 13, 10], "texture": texture},
                    "west": {"uv": [12, 0, 13, 10], "texture": texture},
                    "east": {"uv": [12, 0, 13, 10], "texture": texture},
                    "up": {"uv": [12, 0, 13, 1], "texture": texture},
                    "down": {"uv": [12, 9, 13, 10], "texture": texture}
                }
            },
            {
                "from": [10.95, 2, 5.2], "to": [11.45, 12, 10.8],
                "faces": {
                    "north": {"uv": [13, 0, 14, 10], "texture": texture},
                    "south": {"uv": [13, 0, 14, 10], "texture": texture},
                    "west": {"uv": [13, 0, 14, 10], "texture": texture},
                    "east": {"uv": [13, 0, 14, 10], "texture": texture},
                    "up": {"uv": [13, 0, 14, 1], "texture": texture},
                    "down": {"uv": [13, 9, 14, 10], "texture": texture}
                }
            }
        ],
        "display": {
            "thirdperson_righthand": {
                "rotation": [0, -90, 55],
                "translation": [0, 4, 0],
                "scale": [0.58, 0.58, 0.58]
            },
            "thirdperson_lefthand": {
                "rotation": [0, 90, -55],
                "translation": [0, 4, 0],
                "scale": [0.58, 0.58, 0.58]
            },
            "firstperson_righthand": {
                "rotation": [0, -90, 25],
                "translation": [1.13, 3.2, 1.13],
                "scale": [0.5, 0.5, 0.5]
            },
            "firstperson_lefthand": {
                "rotation": [0, 90, -25],
                "translation": [1.13, 3.2, 1.13],
                "scale": [0.5, 0.5, 0.5]
            },
            "gui": {
                "rotation": [15, -25, 0],
                "translation": [0, 0, 0],
                "scale": [0.9, 0.9, 0.9]
            },
            "ground": {
                "rotation": [0, 0, 0],
                "translation": [0, 2, 0],
                "scale": [0.5, 0.5, 0.5]
            }
        }
    }
    return model


def patch_jar(path: Path) -> None:
    fd, temp = tempfile.mkstemp(suffix=".jar", dir=str(path.parent))
    os.close(fd)
    temp_path = Path(temp)
    changed_model = False
    changed_texture = False
    try:
        with zipfile.ZipFile(path, "r") as source, zipfile.ZipFile(temp_path, "w") as target:
            for info in source.infolist():
                if info.filename == MODEL:
                    data = (json.dumps(flashlight_model(), ensure_ascii=False, indent=2) + "\n").encode("utf-8")
                    changed_model = True
                elif info.filename == TEXTURE:
                    buffer = BytesIO()
                    make_texture().save(buffer, format="PNG", optimize=False)
                    data = buffer.getvalue()
                    changed_texture = True
                else:
                    data = source.read(info.filename)
                target.writestr(info, data)

            if not changed_model:
                target.writestr(MODEL, (json.dumps(flashlight_model(), ensure_ascii=False, indent=2) + "\n").encode("utf-8"))
            if not changed_texture:
                buffer = BytesIO()
                make_texture().save(buffer, format="PNG", optimize=False)
                target.writestr(TEXTURE, buffer.getvalue())

        with zipfile.ZipFile(temp_path, "r") as check:
            bad = check.testzip()
            if bad:
                raise SystemExit("Bad ZIP entry: " + bad)
            model = json.loads(check.read(MODEL).decode("utf-8"))
            assert model["textures"]["flashlight"] == "maniaclives:item/flashlight"
            assert model["display"]["firstperson_righthand"]["scale"] == [0.5, 0.5, 0.5]
            texture = Image.open(BytesIO(check.read(TEXTURE))).convert("RGBA")
            assert texture.size == (16, 16)
            assert texture.getbbox() is not None

        os.replace(temp_path, path)
        print("PASS: custom 3D flashlight model, display transforms and unified 16x16 icy UV texture.")
    finally:
        if temp_path.exists():
            temp_path.unlink()


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Usage: patch_flashlight_item.py <maniaclives.jar>")
    patch_jar(Path(sys.argv[1]))
