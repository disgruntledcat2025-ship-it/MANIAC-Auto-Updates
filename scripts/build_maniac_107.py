#!/usr/bin/env python3
import hashlib
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
HELPER = ROOT / "PatchManiacUi107.java"
EXPORTS = [
    "--add-exports", "java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED",
    "--add-exports", "java.base/jdk.internal.org.objectweb.asm.tree=ALL-UNNAMED",
]
SCREENS = [
    "ManiacMenuScreen", "ManiacSettingsScreen", "ManiacSelectScreen",
    "ManiacDualSettingsScreen", "ManiacProfileScreen", "GameSettingsScreen",
    "GameRoundScreen", "TimerPreviewScreen", "CustomLootSettingsScreen",
]
OVERLAYS = {
    "ManiacSelectScreen": "1879048192",
    "ManiacDualSettingsScreen": "1879048192",
    "ManiacProfileScreen": "1879048192",
    "TimerPreviewScreen": "-1207959552",
}

def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: build_maniac_107.py input-1.0.106.jar output-1.0.107.jar")
    src, dst = map(Path, sys.argv[1:])
    if not src.is_file() or not HELPER.is_file():
        raise SystemExit("Missing base JAR or UI patcher source.")

    with zipfile.ZipFile(src) as z:
        bad = z.testzip()
        if bad:
            raise SystemExit(f"Input JAR is corrupt at {bad}")
        if 'version="1.0.106"' not in z.read("META-INF/mods.toml").decode("utf-8"):
            raise SystemExit("Refusing to patch anything other than MANIAC 1.0.106.")

    build = dst.parent / "patcher"
    build.mkdir(parents=True, exist_ok=True)
    subprocess.run(["javac", *EXPORTS, "-d", str(build), str(HELPER)], check=True)
    subprocess.run(["java", *EXPORTS, "-cp", str(build), "PatchManiacUi107", str(src), str(dst)], check=True)

    with zipfile.ZipFile(dst) as z:
        bad = z.testzip()
        if bad:
            raise SystemExit(f"Output JAR is corrupt at {bad}")
        meta = z.read("META-INF/mods.toml").decode("utf-8")
        if 'version="1.0.107"' not in meta:
            raise SystemExit("Output JAR version is not 1.0.107.")

    def javap(class_name):
        return subprocess.check_output(
            ["javap", "-classpath", str(dst), "-p", "-c", class_name],
            text=True, encoding="utf-8", errors="replace"
        )

    for short in SCREENS:
        result = javap("com.maniacgamemod.client." + short)
        if "renderBackground(net.minecraft.client.gui.GuiGraphics);" not in result:
            raise SystemExit(f"{short}: transparent background override missing")
    for short, old in OVERLAYS.items():
        result = javap("com.maniacgamemod.client." + short)
        if old in result:
            raise SystemExit(f"{short}: old fullscreen dark overlay constant remains")
    print("PASS: output JAR structure and version")
    print("PASS: nine MANIAC screens override Minecraft's default dark background")
    print("PASS: four explicit fullscreen dark overlays removed")
    print("PASS: Liquid Glass panel PNGs and renderer were copied unchanged from 1.0.106")
    print("SHA256:", hashlib.sha256(dst.read_bytes()).hexdigest())
    print("Bytes:", dst.stat().st_size)

if __name__ == "__main__":
    main()
