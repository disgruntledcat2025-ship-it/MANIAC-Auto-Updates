#!/usr/bin/env python3
"""Bump the already patched MANIAC JAR from 1.0.128 to 1.0.129."""
from __future__ import annotations
import os
import sys
import tempfile
import zipfile
from pathlib import Path

def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("Usage: bump_version.py <jar>")
    jar = Path(sys.argv[1])
    fd, temp = tempfile.mkstemp(suffix=".jar", dir=str(jar.parent))
    os.close(fd)
    temp_path = Path(temp)
    changed = 0
    try:
        with zipfile.ZipFile(jar, "r") as src, zipfile.ZipFile(temp_path, "w") as dst:
            for info in src.infolist():
                data = src.read(info.filename)
                if info.filename == "META-INF/mods.toml":
                    text = data.decode("utf-8")
                    if 'modId="maniacgamemod"' not in text or 'version="1.0.128"' not in text:
                        raise SystemExit("Base metadata must be MANIAC 1.0.128.")
                    text = text.replace('version="1.0.128"', 'version="1.0.129"', 1)
                    data = text.encode("utf-8")
                    changed += 1
                dst.writestr(info, data)
        if changed != 1:
            raise SystemExit(f"Expected one mods.toml entry, found {changed}")
        with zipfile.ZipFile(temp_path) as check:
            bad = check.testzip()
            if bad:
                raise SystemExit("Bad ZIP entry: " + bad)
            meta = check.read("META-INF/mods.toml").decode("utf-8")
            if 'version="1.0.129"' not in meta:
                raise SystemExit("Version bump did not apply.")
        os.replace(temp_path, jar)
        print("PASS: MANIAC metadata bumped to 1.0.129.")
    finally:
        if temp_path.exists():
            temp_path.unlink()

if __name__ == "__main__":
    main()
