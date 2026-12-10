#!/usr/bin/env python3
"""Build MANIAC 1.0.108: repair Yeti sword and icicle item resources only."""
import base64
import hashlib
import io
import json
import sys
import zipfile
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent
ASSET_DIR = ROOT / "assets"

MODELS = {
    "assets/maniacgamemod/models/item/yeti_sword.json": {
        "parent": "minecraft:item/handheld",
        "textures": {"layer0": "maniacgamemod:item/yeti_sword"},
    },
    "assets/maniacgamemod/models/item/icicle_sword.json": {
        "parent": "minecraft:item/handheld",
        "textures": {"layer0": "maniacgamemod:item/icicle_sword"},
    },
    "assets/maniacgamemod/models/item/icicle_trap.json": {
        "parent": "minecraft:item/generated",
        "textures": {"layer0": "maniacgamemod:item/icicle_trap"},
        "gui_light": "front",
    },
    "assets/minecraft/models/item/pointed_dripstone.json": {
        "parent": "minecraft:block/pointed_dripstone",
        "overrides": [{
            "predicate": {"custom_model_data": 12498},
            "model": "maniacgamemod:item/icicle_trap",
        }],
    },
    "assets/minecraft/models/item/iron_sword.json": {
        "parent": "minecraft:item/handheld",
        "textures": {"layer0": "minecraft:item/iron_sword"},
        "overrides": [{
            "predicate": {"custom_model_data": 12497},
            "model": "maniacgamemod:item/icicle_sword",
        }],
    },
}

ASSET_FILES = {
    "yeti_sword.png": "yeti_sword_32.png.b64",
    "icicle_sword.png": "icicle_sword_32.png.b64",
    "icicle_trap.png": "icicle_trap_32.png.b64",
}


def load_texture(name, b64file):
    encoded = (ASSET_DIR / b64file).read_text(encoding="ascii").strip()
    data = base64.b64decode(encoded, validate=True)
    im = Image.open(io.BytesIO(data)).convert("RGBA")
    if im.size != (32, 32):
        raise ValueError(f"{name}: expected 32x32, got {im.size}")
    alpha = im.getchannel("A")
    if alpha.getextrema()[1] != 255 or alpha.getbbox() is None:
        raise ValueError(f"{name}: texture has no fully opaque visible pixels")
    if not set(alpha.getdata()).issubset({0, 255}):
        raise ValueError(f"{name}: expected crisp binary transparency")
    return data


def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: build_maniac_108.py input-1.0.107.jar output-1.0.108.jar")
    src, dst = map(Path, sys.argv[1:])
    if not src.is_file():
        raise SystemExit(f"Missing base JAR: {src}")

    with zipfile.ZipFile(src, "r") as zin:
        if zin.testzip():
            raise SystemExit("Base JAR ZIP integrity failed")
        meta = zin.read("META-INF/mods.toml").decode("utf-8")
        if 'version="1.0.107"' not in meta:
            raise SystemExit("Refusing to patch anything except MANIAC 1.0.107")
        required = [
            "com/maniacgamemod/item/ModItems.class",
            "com/maniacgamemod/item/YetiSwordSupplier.class",
            "com/maniacgamemod/ManiacGameMod.class",
            "assets/maniacgamemod/models/item/yeti_sword.json",
            "assets/maniacgamemod/models/item/icicle_sword.json",
            "assets/maniacgamemod/models/item/icicle_trap.json",
            "assets/minecraft/models/item/pointed_dripstone.json",
            "assets/minecraft/models/item/iron_sword.json",
        ]
        missing = [p for p in required if p not in zin.namelist()]
        if missing:
            raise SystemExit("Expected base entries missing: " + ", ".join(missing))

        replacements = {}
        for path, model in MODELS.items():
            replacements[path] = (json.dumps(model, indent=2) + "\n").encode("utf-8")
        replacements["META-INF/mods.toml"] = meta.replace(
            'version="1.0.107"', 'version="1.0.108"', 1
        ).encode("utf-8")
        for texture, b64file in ASSET_FILES.items():
            replacements[f"assets/maniacgamemod/textures/item/{texture}"] = load_texture(texture, b64file)

        dst.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zout:
            for entry in zin.infolist():
                data = replacements.pop(entry.filename, None)
                if data is None:
                    data = zin.read(entry.filename)
                zout.writestr(entry, data)
            for name, data in replacements.items():
                zout.writestr(name, data)

    with zipfile.ZipFile(dst, "r") as z:
        if z.testzip():
            raise SystemExit("Output JAR ZIP integrity failed")
        if 'version="1.0.108"' not in z.read("META-INF/mods.toml").decode("utf-8"):
            raise SystemExit("Wrong output version")

        # Models must parse and all mod-owned texture references must resolve.
        for path in MODELS:
            model = json.loads(z.read(path))
            if "parent" not in model:
                raise SystemExit(f"Missing parent in {path}")
            for value in model.get("textures", {}).values():
                if value.startswith("maniacgamemod:"):
                    texture = "assets/maniacgamemod/textures/" + value.split(":", 1)[1] + ".png"
                    if texture not in z.namelist():
                        raise SystemExit(f"Unresolved texture {value} in {path}")

        pointed = json.loads(z.read("assets/minecraft/models/item/pointed_dripstone.json"))
        iron = json.loads(z.read("assets/minecraft/models/item/iron_sword.json"))
        if pointed["overrides"][0]["predicate"]["custom_model_data"] != 12498:
            raise SystemExit("Icicle CMD 12498 override missing")
        if pointed["overrides"][0]["model"] != "maniacgamemod:item/icicle_trap":
            raise SystemExit("Icicle model target missing")
        if iron["overrides"][0]["predicate"]["custom_model_data"] != 12497:
            raise SystemExit("Sword fallback CMD 12497 override missing")

        # Verify gameplay bytecode is unchanged from 1.0.107.
        with zipfile.ZipFile(src, "r") as base:
            for name in z.namelist():
                if name.endswith(".class") and z.read(name) != base.read(name):
                    raise SystemExit(f"Unexpected gameplay/code change: {name}")

    digest = hashlib.sha256(dst.read_bytes()).hexdigest()
    print("PASS: JAR integrity and 1.0.108 metadata")
    print("PASS: Yeti sword model uses opaque 32x32 handheld sprite")
    print("PASS: pointed_dripstone CMD 12498 uses opaque 32x32 icicle sprite")
    print("PASS: iron_sword CMD 12497 fallback uses the same ice sword sprite")
    print("PASS: all class files unchanged from 1.0.107")
    print(f"Bytes: {dst.stat().st_size}")
    print(f"SHA256: {digest}")


if __name__ == "__main__":
    main()
