#!/usr/bin/env python3
"""Build MANIAC 1.0.104: persist the Yeti choice and restore frosted liquid-glass panels."""
import hashlib
import re
import struct
import sys
import zipfile
from io import BytesIO
from pathlib import Path

from PIL import Image

MODS_TOML = "META-INF/mods.toml"
SAVE_PACKET_CLASS = "com/maniacgamemod/ManiacGameMod$SaveSettingsPacket.class"
TEXTURES = {
    "assets/maniacgamemod/textures/gui/menu_panel_smooth.png": {
        "scale": 0.55, "tint": (69, 92, 119), "mix": 0.55,
    },
    "assets/maniacgamemod/textures/gui/menu_panel_smooth_light.png": {
        "scale": 0.55, "tint": (221, 238, 255), "mix": 0.30,
    },
    "assets/maniacgamemod/textures/gui/menu_panel_black_abyss_overlay.png": {
        "scale": 0.30, "tint": (18, 34, 55), "mix": 0.65,
    },
}


def u2(data, pos):
    return struct.unpack_from(">H", data, pos)[0]


def u4(data, pos):
    return struct.unpack_from(">I", data, pos)[0]


def patch_save_packet(data, apply_patch=True):
    """Raise all three persisted maniac type clamps from 0..1 to 0..2, or verify them."""
    b = bytearray(data)
    if u4(b, 0) != 0xCAFEBABE:
        raise ValueError("SaveSettingsPacket is not a Java class file")

    cp_count = u2(b, 8)
    p = 10
    utf = {}
    i = 1
    while i < cp_count:
        tag = b[p]
        p += 1
        if tag == 1:
            n = u2(b, p)
            p += 2
            utf[i] = bytes(b[p:p+n]).decode("utf-8", "replace")
            p += n
        elif tag in (3, 4):
            p += 4
        elif tag in (5, 6):
            p += 8
            i += 1
        elif tag == 7 or tag in (8, 16, 19, 20):
            p += 2
        elif tag in (9, 10, 11, 12, 17, 18):
            p += 4
        elif tag == 15:
            p += 3
        else:
            raise ValueError(f"Unknown constant-pool tag {tag}")
        i += 1

    p += 6
    interfaces = u2(b, p)
    p += 2 + 2 * interfaces
    fields = u2(b, p)
    p += 2
    for _ in range(fields):
        p += 6
        attrs = u2(b, p)
        p += 2
        for _ in range(attrs):
            p += 6 + u4(b, p + 2)

    methods = u2(b, p)
    p += 2
    for _ in range(methods):
        name = utf.get(u2(b, p + 2), "")
        desc = utf.get(u2(b, p + 4), "")
        attrs = u2(b, p + 6)
        p += 8
        for _ in range(attrs):
            attr_name = utf.get(u2(b, p), "")
            attr_len = u4(b, p + 2)
            content = p + 6
            if name == "<init>" and desc == "(IIIIZIIII)V" and attr_name == "Code":
                code_start = content + 4
                code_len = u4(b, code_start)
                code_start += 4
                code = bytes(b[code_start:code_start + code_len])
                expected_opcode = 0x04 if apply_patch else 0x05
                offsets = (19, 32, 45)
                for offset in offsets:
                    if offset >= len(code) or code[offset] != expected_opcode:
                        raise ValueError(
                            f"Unexpected SaveSettingsPacket constructor at bytecode offset {offset}: "
                            f"got {code[offset] if offset < len(code) else 'EOF'}"
                        )
                if apply_patch:
                    for offset in offsets:
                        b[code_start + offset] = 0x05  # iconst_2
                return bytes(b)
            p += 6 + attr_len

    raise ValueError("SaveSettingsPacket constructor (IIIIZIIII)V was not found")


def frost_texture(data, cfg, label):
    image = Image.open(BytesIO(data)).convert("RGBA")
    pixels = image.load()
    scale = cfg["scale"]
    target = cfg["tint"]
    mix = cfg["mix"]
    for y in range(image.height):
        vertical = 0.025 * (1.0 - y / max(1, image.height - 1))
        for x in range(image.width):
            r, g, b, a = pixels[x, y]
            if a == 0:
                continue
            amount = min(0.85, mix + vertical)
            nr = round(r * (1.0 - amount) + target[0] * amount)
            ng = round(g * (1.0 - amount) + target[1] * amount)
            nb = round(b * (1.0 - amount) + target[2] * amount)
            na = max(0, min(255, round(a * scale)))
            pixels[x, y] = (nr, ng, nb, na)

    out = BytesIO()
    image.save(out, format="PNG", optimize=True)
    result = out.getvalue()
    check = Image.open(BytesIO(result)).convert("RGBA")
    center_alpha = check.getpixel((check.width // 2, check.height // 2))[3]
    if center_alpha <= 0 or center_alpha >= 120:
        raise ValueError(f"{label}: frosted panel alpha is outside expected translucent range: {center_alpha}")
    return result, center_alpha


def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: build_maniac_104.py input.jar output.jar")
    source, output = map(Path, sys.argv[1:])
    temp = output.with_suffix(output.suffix + ".tmp")
    with zipfile.ZipFile(source, "r") as zin:
        names = set(zin.namelist())
        required = {MODS_TOML, SAVE_PACKET_CLASS, *TEXTURES.keys()}
        missing = required - names
        if missing:
            raise ValueError("Input JAR missing required entries: " + ", ".join(sorted(missing)))

        texture_alpha = {}
        with zipfile.ZipFile(temp, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zout:
            for info in zin.infolist():
                data = zin.read(info.filename)
                if info.filename == SAVE_PACKET_CLASS:
                    data = patch_save_packet(data)
                elif info.filename in TEXTURES:
                    data, center_alpha = frost_texture(data, TEXTURES[info.filename], info.filename)
                    texture_alpha[info.filename] = center_alpha
                elif info.filename == MODS_TOML:
                    meta = data.decode("utf-8")
                    meta, count = re.subn(
                        r'(?m)^version="1\.0\.103"$',
                        'version="1.0.104"', meta, count=1
                    )
                    if count != 1:
                        raise ValueError("Could not change mod version from 1.0.103 to 1.0.104")
                    data = meta.encode("utf-8")
                zout.writestr(info, data)

    temp.replace(output)
    with zipfile.ZipFile(output, "r") as z:
        bad = z.testzip()
        if bad:
            raise ValueError("JAR integrity check failed at " + bad)
        meta = z.read(MODS_TOML).decode("utf-8")
        patched = z.read(SAVE_PACKET_CLASS)
        if patch_save_packet(patched, apply_patch=False) != patched:
            raise ValueError("Persisted Yeti selection bytecode did not remain patched")
        for path in TEXTURES:
            Image.open(BytesIO(z.read(path))).verify()
    if 'version="1.0.104"' not in meta:
        raise ValueError("Output JAR does not report version 1.0.104")
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    print("Built:", output, "bytes:", output.stat().st_size)
    print("SHA256:", digest)
    print("Version: 1.0.104")
    print("Yeti persistence: SaveSettingsPacket now accepts type IDs 0, 1, and 2")
    for path, alpha in texture_alpha.items():
        print(f"Frosted texture: {path} center_alpha={alpha}")


if __name__ == "__main__":
    main()
