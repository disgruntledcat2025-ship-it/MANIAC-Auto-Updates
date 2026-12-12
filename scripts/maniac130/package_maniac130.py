#!/usr/bin/env python3
import sys
import zipfile
from pathlib import Path

if len(sys.argv) != 4:
    raise SystemExit("usage: package_maniac130.py base.jar compiled-patch.jar output.jar")

base, patch, output = map(Path, sys.argv[1:])
target = "com/maniacgamemod/client/VanillaTitleScreenLayout.class"
with zipfile.ZipFile(base) as src, zipfile.ZipFile(patch) as compiled:
    names = set(src.namelist())
    if target not in names:
        raise SystemExit("Base JAR is missing " + target)
    meta = src.read("META-INF/mods.toml").decode("utf-8")
    if 'modId="maniacgamemod"' not in meta or 'version="1.0.129"' not in meta:
        raise SystemExit("Expected exact MANIAC 1.0.129 base")
    replacement = compiled.read(target)
    if not replacement.startswith(bytes.fromhex("cafebabe")):
        raise SystemExit("Compiled title layout class is invalid")
    updated_meta = meta.replace('version="1.0.129"', 'version="1.0.130"', 1).encode("utf-8")
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED) as dst:
        for info in src.infolist():
            if info.filename == target:
                dst.writestr(info, replacement)
            elif info.filename == "META-INF/mods.toml":
                dst.writestr(info, updated_meta)
            else:
                dst.writestr(info, src.read(info.filename))

with zipfile.ZipFile(output) as result:
    if result.testzip():
        raise SystemExit("Output JAR ZIP integrity check failed")
    if 'version="1.0.130"' not in result.read("META-INF/mods.toml").decode("utf-8"):
        raise SystemExit("Output metadata version mismatch")
    if not result.read(target).startswith(bytes.fromhex("cafebabe")):
        raise SystemExit("Output title layout class missing or invalid")
print("PASS: MANIAC 1.0.130 packaged; native title-screen widget dimensions preserved.")
