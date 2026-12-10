#!/usr/bin/env python3
"""Build MANIAC 1.0.105: preserve Yeti through sync/start and restore translucent frosted glass."""
import hashlib
import re
import struct
import sys
import zipfile
from io import BytesIO
from pathlib import Path
from PIL import Image

MODS_TOML = "META-INF/mods.toml"
GUI_CLASS = "com/maniacgamemod/client/ManiacGuiUtils.class"

PATCH_METHODS = {
    "com/maniacgamemod/ManiacGameMod$HostStatePacket.class": {
        ("<init>", "(ZZZZIIIIIII)V"): {
            39: (0x04, 0x05), 53: (0x04, 0x05), 67: (0x04, 0x05),
        },
    },
    "com/maniacgamemod/ManiacGameMod$StartGamePacket.class": {
        ("<init>", "(IIIII)V"): {
            6: (0x04, 0x05), 19: (0x04, 0x05), 32: (0x04, 0x05),
        },
    },
    "com/maniacgamemod/ManiacGameMod$ClientEvents.class": {
        ("setHostState", "(ZZZZIIIII)V"): {
            56: (0x04, 0x05),
        },
    },
}

GUI_COLORS = {
    45: (1291451647, 0x24E7F7FF),
    46: (1002561784, 0x20BDE4FA),
    59: (1174405119, 0x28FFFFFF),
    61: (530370033, 0x189CCDF1),
    65: (738197503, 0x20FFFFFF),
    71: (393131496, 0x146EB5E8),
    80: (638399831, 0x1E0D3557),
    85: (-771751937, 0x60FFFFFF),
    86: (-1175915012, 0x50DDEFF9),
    87: (-1761607681, 0x50FFFFFF),
    88: (318767103, 0x16FFFFFF),
    89: (548002037, 0x20A9D8F5),
    90: (-520093697, 0x50FFFFFF),
    94: (1485224158, 0x4A86B8DE),
    95: (-1073741825, 0x34FFFFFF),
}

TEXTURE_CFG = {
    "assets/maniacgamemod/textures/gui/menu_panel_smooth.png": {
        "alpha": 0.64, "tint": (48, 78, 112), "mix": 0.72,
    },
    "assets/maniacgamemod/textures/gui/menu_panel_smooth_light.png": {
        "alpha": 0.78, "tint": (224, 239, 255), "mix": 0.34,
    },
    "assets/maniacgamemod/textures/gui/menu_panel_black_abyss_overlay.png": {
        "alpha": 0.12, "tint": (27, 54, 83), "mix": 0.88,
    },
}


def u2(b, p): return struct.unpack_from(">H", b, p)[0]
def u4(b, p): return struct.unpack_from(">I", b, p)[0]


def parse_cp(b):
    if u4(b, 0) != 0xCAFEBABE:
        raise ValueError("Invalid class file magic")
    count, p = u2(b, 8), 10
    utf, ints, positions = {}, {}, {}
    i = 1
    while i < count:
        tag = b[p]
        p += 1
        if tag == 1:
            n = u2(b, p)
            p += 2
            utf[i] = bytes(b[p:p+n]).decode("utf-8", "replace")
            p += n
        elif tag in (3, 4):
            if tag == 3:
                ints[i] = struct.unpack_from(">i", b, p)[0]
                positions[i] = p
            p += 4
        elif tag in (5, 6):
            p += 8
            i += 1
        elif tag in (7, 8, 16, 19, 20):
            p += 2
        elif tag in (9, 10, 11, 12, 17, 18):
            p += 4
        elif tag == 15:
            p += 3
        else:
            raise ValueError(f"Unknown constant pool tag {tag}")
        i += 1
    return p, utf, ints, positions


def patch_methods(data, patches, label):
    b = bytearray(data)
    p, utf, _, _ = parse_cp(b)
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
    found = set()
    for _ in range(methods):
        name = utf.get(u2(b, p + 2), "")
        desc = utf.get(u2(b, p + 4), "")
        attrs = u2(b, p + 6)
        p += 8
        for _ in range(attrs):
            attr_name = utf.get(u2(b, p), "")
            attr_len = u4(b, p + 2)
            content = p + 6
            if (name, desc) in patches and attr_name == "Code":
                code_len = u4(b, content + 4)
                code_start = content + 8
                for offset, (old, new) in patches[(name, desc)].items():
                    if offset >= code_len:
                        raise ValueError(f"{label}:{name}{desc}: offset {offset} out of range")
                    actual = b[code_start + offset]
                    if actual != old:
                        raise ValueError(
                            f"{label}:{name}{desc}@{offset}: expected opcode 0x{old:02x}, got 0x{actual:02x}"
                        )
                    b[code_start + offset] = new
                found.add((name, desc))
            p += 6 + attr_len
    missing = set(patches) - found
    if missing:
        raise ValueError(f"Missing methods in {label}: {sorted(missing)}")
    return bytes(b)


def patch_gui_colors(data):
    b = bytearray(data)
    _, _, ints, positions = parse_cp(b)
    for index, (old, new) in GUI_COLORS.items():
        if ints.get(index) != old:
            raise ValueError(f"ManiacGuiUtils constant #{index} mismatch: {ints.get(index)}")
        struct.pack_into(">I", b, positions[index], new & 0xFFFFFFFF)
    return bytes(b)


def frosted_panel(data, cfg, label):
    im = Image.open(BytesIO(data)).convert("RGBA")
    px = im.load()
    for y in range(im.height):
        for x in range(im.width):
            r, g, blue, a = px[x, y]
            if not a:
                continue
            mix, tint = cfg["mix"], cfg["tint"]
            nr = round(r * (1 - mix) + tint[0] * mix)
            ng = round(g * (1 - mix) + tint[1] * mix)
            nb = round(blue * (1 - mix) + tint[2] * mix)
            shine = 1.0 + 0.05 * (1.0 - y / max(1, im.height - 1))
            px[x, y] = (
                min(255, round(nr * shine)),
                min(255, round(ng * shine)),
                min(255, round(nb * shine)),
                max(0, min(255, round(a * cfg["alpha"]))),
            )
    out = BytesIO()
    im.save(out, format="PNG", optimize=True)
    result = out.getvalue()
    check = Image.open(BytesIO(result)).convert("RGBA")
    active = [a for a in check.getchannel("A").getdata() if a > 0]
    mean_alpha = sum(active) / len(active) if active else 0.0
    max_alpha = max(active) if active else 0
    if not active or mean_alpha > 75 or max_alpha > 115:
        raise ValueError(f"{label}: alpha too high: mean={mean_alpha:.1f}, max={max_alpha}")
    return result, mean_alpha, max_alpha


def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: build_maniac_105.py input.jar output.jar")
    src, dst = map(Path, sys.argv[1:])
    tmp = dst.with_suffix(dst.suffix + ".tmp")
    required = {MODS_TOML, GUI_CLASS, *PATCH_METHODS.keys(), *TEXTURE_CFG.keys()}
    report = {}
    with zipfile.ZipFile(src, "r") as zin:
        missing = required - set(zin.namelist())
        if missing:
            raise ValueError("Missing JAR entries: " + ", ".join(sorted(missing)))
        with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zout:
            for info in zin.infolist():
                data = zin.read(info.filename)
                if info.filename in PATCH_METHODS:
                    data = patch_methods(data, PATCH_METHODS[info.filename], info.filename)
                elif info.filename == GUI_CLASS:
                    data = patch_gui_colors(data)
                elif info.filename in TEXTURE_CFG:
                    data, mean_alpha, max_alpha = frosted_panel(data, TEXTURE_CFG[info.filename], info.filename)
                    report[info.filename] = (mean_alpha, max_alpha)
                elif info.filename == MODS_TOML:
                    meta = data.decode("utf-8")
                    meta, count = re.subn(
                        r'(?m)^version="1\.0\.104"$', 'version="1.0.105"', meta, count=1
                    )
                    if count != 1:
                        raise ValueError("Could not update mods.toml to 1.0.105")
                    data = meta.encode("utf-8")
                zout.writestr(info, data)
    tmp.replace(dst)
    with zipfile.ZipFile(dst, "r") as z:
        bad = z.testzip()
        if bad:
            raise ValueError("JAR integrity check failed: " + bad)
        _, _, ints, _ = parse_cp(z.read(GUI_CLASS))
        for index, (_, new) in GUI_COLORS.items():
            if (ints.get(index, 0) & 0xFFFFFFFF) != new:
                raise ValueError(f"GUI renderer constant #{index} failed verification")
        for path in TEXTURE_CFG:
            Image.open(BytesIO(z.read(path))).verify()
        if 'version="1.0.105"' not in z.read(MODS_TOML).decode("utf-8"):
            raise ValueError("JAR version mismatch")
    digest = hashlib.sha256(dst.read_bytes()).hexdigest()
    print(f"Built: {dst} bytes={dst.stat().st_size}")
    print(f"SHA256: {digest}")
    print("Version: 1.0.105")
    print("Patched: HostStatePacket x3, StartGamePacket x3, ClientEvents.setHostState x1 -> max type 2")
    print("Patched: liquid-glass renderer ARGB constants x15")
    for path, (mean_alpha, max_alpha) in report.items():
        print(f"Frosted panel: {path} mean_alpha={mean_alpha:.1f} max_alpha={max_alpha}")


if __name__ == "__main__":
    main()
