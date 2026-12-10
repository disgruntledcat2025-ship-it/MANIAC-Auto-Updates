#!/usr/bin/env python3
"""Build MANIAC 1.0.103 with corrected JVM operand stacks in theme wrappers."""
import hashlib
import re
import struct
import sys
import zipfile
from pathlib import Path

MODS_TOML = "META-INF/mods.toml"
PATCHES = {
    "com/maniacgamemod/client/ManiacClientSettings.class": {
        "themePartColor(Ljava/lang/String;I)I": "settings_theme_part",
    },
    "com/maniacgamemod/client/ManiacGuiUtils.class": {
        "themeColor(Ljava/lang/String;I)I": "gui_theme_color",
        "themeRoleFill(Ljava/lang/String;I)I": "gui_theme_role_fill",
        "resolveThemeTextColor(ILjava/lang/String;)I": "gui_resolve_text_color",
    },
}


def u2(data, pos):
    return struct.unpack_from(">H", data, pos)[0]


def u4(data, pos):
    return struct.unpack_from(">I", data, pos)[0]


def invokestatic(ref):
    return b"\xb8" + struct.pack(">H", ref)


def parse_constant_pool(data):
    if u4(data, 0) != 0xCAFEBABE:
        raise ValueError("Invalid Java class file")
    cp_count = u2(data, 8)
    p = 10
    utf, classes, name_types, method_refs = {}, {}, {}, {}
    i = 1
    while i < cp_count:
        tag = data[p]
        p += 1
        if tag == 1:
            n = u2(data, p)
            p += 2
            utf[i] = data[p:p+n].decode("utf-8", "replace")
            p += n
        elif tag in (3, 4):
            p += 4
        elif tag in (5, 6):
            p += 8
            i += 1
        elif tag == 7:
            classes[i] = u2(data, p)
            p += 2
        elif tag in (8, 16, 19, 20):
            p += 2
        elif tag in (9, 10, 11):
            a, c = u2(data, p), u2(data, p + 2)
            p += 4
            if tag == 10:
                method_refs[i] = (a, c)
        elif tag == 12:
            name_types[i] = (u2(data, p), u2(data, p + 2))
            p += 4
        elif tag in (17, 18):
            p += 4
        elif tag == 15:
            p += 3
        else:
            raise ValueError(f"Unknown constant-pool tag: {tag}")
        i += 1

    def methodref(owner, name, desc):
        for idx, (class_idx, nt_idx) in method_refs.items():
            owner_name = utf.get(classes.get(class_idx, -1), "")
            name_idx, desc_idx = name_types[nt_idx]
            if (owner_name == owner and utf.get(name_idx) == name
                    and utf.get(desc_idx) == desc):
                return idx
        raise ValueError(f"Missing method reference: {owner}.{name}{desc}")

    return p, utf, methodref


def make_code(kind, methodref):
    theme = methodref("com/maniacgamemod/client/ManiacClientSettings", "theme", "()I")
    if kind == "settings_theme_part":
        legacy = methodref("com/maniacgamemod/client/ManiacClientSettings",
                           "legacy$themePartColor", "(Ljava/lang/String;I)I")
        palette = methodref("com/maniacgamemod/client/NewYearPalette",
                            "color", "(ILjava/lang/String;I)I")
        # [theme,key,key,fallback] -> [theme,key,legacyColor] -> [result]
        return invokestatic(theme) + b"\x2a\x59\x1b" + invokestatic(legacy) + invokestatic(palette) + b"\xac"
    if kind == "gui_theme_color":
        legacy = methodref("com/maniacgamemod/client/ManiacGuiUtils",
                           "legacy$themeColor", "(Ljava/lang/String;I)I")
        palette = methodref("com/maniacgamemod/client/NewYearPalette",
                            "color", "(ILjava/lang/String;I)I")
        return invokestatic(theme) + b"\x2a\x59\x1b" + invokestatic(legacy) + invokestatic(palette) + b"\xac"
    if kind == "gui_theme_role_fill":
        legacy = methodref("com/maniacgamemod/client/ManiacGuiUtils",
                           "legacy$themeRoleFill", "(Ljava/lang/String;I)I")
        palette = methodref("com/maniacgamemod/client/NewYearPalette",
                            "roleFill", "(ILjava/lang/String;I)I")
        return invokestatic(theme) + b"\x2a\x59\x1b" + invokestatic(legacy) + invokestatic(palette) + b"\xac"
    if kind == "gui_resolve_text_color":
        legacy = methodref("com/maniacgamemod/client/ManiacGuiUtils",
                           "legacy$resolveThemeTextColor", "(ILjava/lang/String;)I")
        palette = methodref("com/maniacgamemod/client/NewYearPalette",
                            "textColor", "(ILjava/lang/String;I)I")
        # [theme,role,fallback,role] -> [theme,role,legacyColor] -> [result]
        return invokestatic(theme) + b"\x2b\x1a\x2b" + invokestatic(legacy) + invokestatic(palette) + b"\xac"
    raise ValueError("Unknown patch kind: " + kind)


def patch_class(data, patches, label):
    cp_end, utf, methodref = parse_constant_pool(data)
    p = cp_end + 6
    interface_count = u2(data, p)
    p += 2 + 2 * interface_count
    field_count = u2(data, p)
    p += 2
    for _ in range(field_count):
        p += 6
        attr_count = u2(data, p)
        p += 2
        for _ in range(attr_count):
            attr_len = u4(data, p + 2)
            p += 6 + attr_len

    method_count = u2(data, p)
    p += 2
    output = bytearray(data[:p])
    found = set()

    for _ in range(method_count):
        method_start = p
        name = utf.get(u2(data, p + 2), "")
        desc = utf.get(u2(data, p + 4), "")
        key = name + desc
        attr_count = u2(data, p + 6)
        q = p + 8
        output.extend(data[method_start:method_start + 8])
        for _attr in range(attr_count):
            attr_start = q
            attr_name = utf.get(u2(data, q), "")
            attr_len = u4(data, q + 2)
            content_start = q + 6
            content_end = content_start + attr_len
            if key in patches and attr_name == "Code":
                code_start = content_start + 4
                old_code_len = u4(data, code_start)
                tail_start = code_start + 4 + old_code_len
                tail = data[tail_start:content_end]

                if len(tail) < 4:
                    raise ValueError(f"Malformed Code tail in {label}:{key}")
                ex_count = u2(tail, 0)
                nested_count_pos = 2 + 8 * ex_count
                if nested_count_pos + 2 > len(tail):
                    raise ValueError(f"Malformed exception table in {label}:{key}")
                nested_count = u2(tail, nested_count_pos)
                r = nested_count_pos + 2
                nested_names = []
                for _n in range(nested_count):
                    if r + 6 > len(tail):
                        raise ValueError(f"Malformed nested Code attribute in {label}:{key}")
                    ni = u2(tail, r)
                    ln = u4(tail, r + 2)
                    nested_names.append(utf.get(ni, ""))
                    r += 6 + ln
                if r != len(tail) or "StackMapTable" in nested_names:
                    raise ValueError(f"Unexpected Code metadata in {label}:{key}")

                code = make_code(patches[key], methodref)
                max_stack = max(u2(data, content_start), 4)
                max_locals = max(u2(data, content_start + 2), 2)
                content = struct.pack(">HHI", max_stack, max_locals, len(code)) + code + tail
                attr = bytearray(data[attr_start:attr_start + 6] + content)
                struct.pack_into(">I", attr, 2, len(content))
                output.extend(attr)
                found.add(key)
            else:
                output.extend(data[attr_start:content_end])
            q = content_end
        p = q

    output.extend(data[p:])
    missing = set(patches) - found
    if missing:
        raise ValueError(f"Methods not patched in {label}: {sorted(missing)}")
    return bytes(output)


def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: build_maniac_hotfix.py input.jar output.jar")
    source, output = map(Path, sys.argv[1:])
    temp = output.with_suffix(output.suffix + ".tmp")
    with zipfile.ZipFile(source, "r") as zin:
        names = set(zin.namelist())
        missing = (set(PATCHES) | {MODS_TOML}) - names
        if missing:
            raise ValueError("Input JAR is missing required files: " + ", ".join(sorted(missing)))
        with zipfile.ZipFile(temp, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zout:
            for info in zin.infolist():
                data = zin.read(info.filename)
                if info.filename in PATCHES:
                    data = patch_class(data, PATCHES[info.filename], info.filename)
                elif info.filename == MODS_TOML:
                    text = data.decode("utf-8")
                    text, count = re.subn(r'(?m)^version="1\.0\.100"$',
                                          'version="1.0.103"', text, count=1)
                    if count != 1:
                        raise ValueError("Could not change mod version to 1.0.103")
                    data = text.encode("utf-8")
                zout.writestr(info, data)
    temp.replace(output)
    with zipfile.ZipFile(output) as z:
        bad = z.testzip()
        if bad:
            raise ValueError("JAR CRC check failed: " + bad)
        for class_path in PATCHES:
            z.read(class_path)
        meta_text = z.read(MODS_TOML).decode("utf-8")
    version_line = next((line for line in meta_text.splitlines() if line.startswith("version=")), "")
    if version_line != 'version="1.0.103"':
        raise ValueError("Output JAR does not report version 1.0.103")
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    print("Built:", output, "bytes:", output.stat().st_size)
    print("SHA256:", digest)
    print("Version: 1.0.103")


if __name__ == "__main__":
    main()
