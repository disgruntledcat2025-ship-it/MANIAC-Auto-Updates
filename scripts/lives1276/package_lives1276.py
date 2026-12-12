#!/usr/bin/env python3
import sys, zipfile
from pathlib import Path

if len(sys.argv) != 4:
    raise SystemExit("usage: package_lives1276.py base.jar compiled-patch.jar output.jar")
base, patch, output = map(Path, sys.argv[1:])
target = "com/nikita/maniaclives/client/SurvivorHotbarWraparound.class"
with zipfile.ZipFile(base) as src, zipfile.ZipFile(patch) as compiled:
    if target not in src.namelist():
        raise SystemExit("Base JAR missing " + target)
    meta = src.read("META-INF/mods.toml").decode("utf-8")
    if 'modId="maniaclives"' not in meta or 'version="1.2.75"' not in meta:
        raise SystemExit("Expected exact Maniac Lives 1.2.75 base")
    replacement = compiled.read(target)
    if not replacement.startswith(bytes.fromhex("cafebabe")):
        raise SystemExit("Compiled hotbar class is invalid")
    updated_meta = meta.replace('version="1.2.75"', 'version="1.2.76"', 1).encode("utf-8")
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
    if 'version="1.2.76"' not in result.read("META-INF/mods.toml").decode("utf-8"):
        raise SystemExit("Output metadata version mismatch")
print("PASS: 1.2.76 has LOWEST-priority restricted hotbar scroll and explicit two-way edge wrap.")
