#!/usr/bin/env python3
"""Build MANIAC 1.0.102 with the corrected themePartColor JVM operand stack."""
import hashlib
import re
import struct
import sys
import zipfile
from pathlib import Path

CLASS_PATH = "com/maniacgamemod/client/ManiacClientSettings.class"
MODS_TOML = "META-INF/mods.toml"

def patch_class(data):
    b = bytearray(data)
    u2 = lambda p: struct.unpack_from(">H", b, p)[0]
    u4 = lambda p: struct.unpack_from(">I", b, p)[0]

    if u4(0) != 0xCAFEBABE:
        raise ValueError("ManiacClientSettings.class is not a Java class file")

    cp_count, p = u2(8), 10
    utf, classes, name_types, method_refs = {}, {}, {}, {}
    i = 1
    while i < cp_count:
        tag = b[p]
        p += 1
        if tag == 1:
            n = u2(p); p += 2
            utf[i] = bytes(b[p:p+n]).decode("utf-8", "replace")
            p += n
        elif tag in (3, 4):
            p += 4
        elif tag in (5, 6):
            p += 8; i += 1
        elif tag == 7:
            classes[i] = u2(p); p += 2
        elif tag in (8, 16, 19, 20):
            p += 2
        elif tag in (9, 10, 11):
            a, c = u2(p), u2(p+2); p += 4
            if tag == 10:
                method_refs[i] = (a, c)
        elif tag == 12:
            name_types[i] = (u2(p), u2(p+2)); p += 4
        elif tag in (17, 18):
            p += 4
        elif tag == 15:
            p += 3
        else:
            raise ValueError("Unknown constant-pool tag: " + str(tag))
        i += 1

    def methodref(owner, name, desc):
        for idx, (class_idx, nt_idx) in method_refs.items():
            owner_name = utf.get(classes.get(class_idx, -1), "")
            name_idx, desc_idx = name_types[nt_idx]
            if (owner_name == owner and utf.get(name_idx) == name
                    and utf.get(desc_idx) == desc):
                return idx
        raise ValueError("Missing method reference: " + owner + "." + name + desc)

    theme_ref = methodref("com/maniacgamemod/client/ManiacClientSettings", "theme", "()I")
    legacy_ref = methodref("com/maniacgamemod/client/ManiacClientSettings",
                           "legacy$themePartColor", "(Ljava/lang/String;I)I")
    palette_ref = methodref("com/maniacgamemod/client/NewYearPalette",
                            "color", "(ILjava/lang/String;I)I")

    p += 6
    interfaces = u2(p); p += 2 + 2 * interfaces
    fields = u2(p); p += 2
    for _ in range(fields):
        p += 6
        count = u2(p); p += 2
        for _ in range(count):
            p += 6 + u4(p+2)

    methods = u2(p); p += 2
    for _ in range(methods):
        name = utf.get(u2(p+2), "")
        desc = utf.get(u2(p+4), "")
        count = u2(p+6)
        p += 8
        for _ in range(count):
            attr_name = utf.get(u2(p), "")
            attr_len = u4(p+2)
            attr_start, content_start = p, p+6
            if name == "themePartColor" and desc == "(Ljava/lang/String;I)I" and attr_name == "Code":
                code_start = content_start + 4
                old_len = u4(code_start)
                tail_start = code_start + 4 + old_len
                tail = bytes(b[tail_start:content_start+attr_len])

                ex_count = struct.unpack_from(">H", tail, 0)[0]
                q = 2 + 8 * ex_count
                nested_count = struct.unpack_from(">H", tail, q)[0]
                q += 2
                nested = []
                for _n in range(nested_count):
                    ni = struct.unpack_from(">H", tail, q)[0]
                    ln = struct.unpack_from(">I", tail, q+2)[0]
                    nested.append(utf.get(ni, ""))
                    q += 6 + ln
                if q != len(tail) or "StackMapTable" in nested:
                    raise ValueError("Unexpected Code metadata; refusing unsafe rewrite")

                # Keep the original key on the stack: [theme,key,key,fallback].
                # legacy(key,fallback) then leaves [theme,key,legacyColor] for palette().
                code = (b"\xb8" + struct.pack(">H", theme_ref)
                        + b"\x2a\x59\x1b"
                        + b"\xb8" + struct.pack(">H", legacy_ref)
                        + b"\xb8" + struct.pack(">H", palette_ref)
                        + b"\xac")
                old_prefix = bytes(b[content_start:code_start])
                max_stack = max(struct.unpack_from(">H", old_prefix, 0)[0], 4)
                max_locals = max(struct.unpack_from(">H", old_prefix, 2)[0], 2)
                content = (struct.pack(">HHI", max_stack, max_locals, len(code))
                           + code + tail)
                attr = bytearray(bytes(b[attr_start:attr_start+6]) + content)
                struct.pack_into(">I", attr, 2, len(content))
                return bytes(b[:attr_start] + attr + b[attr_start+6+attr_len:])
            p += 6 + attr_len

    raise ValueError("themePartColor(String,int) was not found")

def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: build_maniac_hotfix.py input.jar output.jar")
    source, output = map(Path, sys.argv[1:])
    temp = output.with_suffix(output.suffix + ".tmp")
    with zipfile.ZipFile(source, "r") as zin:
        names = set(zin.namelist())
        if CLASS_PATH not in names or MODS_TOML not in names:
            raise ValueError("Input JAR is missing required MANIAC files")
        with zipfile.ZipFile(temp, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zout:
            for info in zin.infolist():
                data = zin.read(info.filename)
                if info.filename == CLASS_PATH:
                    data = patch_class(data)
                elif info.filename == MODS_TOML:
                    text = data.decode("utf-8")
                    text, count = re.subn(r'(?m)^version="1\.0\.100", text, count=1)
                    if count != 1:
                        raise ValueError("Could not change mod version to 1.0.102")
                    data = text.encode("utf-8")
                zout.writestr(info, data)
    temp.replace(output)
    with zipfile.ZipFile(output) as z:
        bad = z.testzip()
        if bad:
            raise ValueError("JAR CRC check failed: " + bad)
        z.read(CLASS_PATH)
        meta_text = z.read(MODS_TOML).decode("utf-8")
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    version_line = next((line for line in meta_text.splitlines() if line.startswith("version=")), "")
    if version_line != 'version="1.0.102"':
        raise ValueError("Output JAR does not report version 1.0.102")
    print("Built:", output, "bytes:", output.stat().st_size)
    print("SHA256:", digest)
    print("Version: 1.0.102")

if __name__ == "__main__":
    main()
,
                                          'version="1.0.102"', text, count=1)
                    if count != 1:
                        raise ValueError("Could not change mod version to 1.0.102")
                    data = text.encode("utf-8")
                zout.writestr(info, data)
    temp.replace(output)
    with zipfile.ZipFile(output) as z:
        bad = z.testzip()
        if bad:
            raise ValueError("JAR CRC check failed: " + bad)
        z.read(CLASS_PATH)
        meta_text = z.read(MODS_TOML).decode("utf-8")
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    version_line = next((line for line in meta_text.splitlines() if line.startswith("version=")), "")
    if version_line != 'version="1.0.102"':
        raise ValueError("Output JAR does not report version 1.0.102")
    print("Built:", output, "bytes:", output.stat().st_size)
    print("SHA256:", digest)
    print("Version: 1.0.102")

if __name__ == "__main__":
    main()
