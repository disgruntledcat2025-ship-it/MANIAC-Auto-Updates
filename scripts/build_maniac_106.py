#!/usr/bin/env python3
import base64
import hashlib
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
ASSET = ROOT / "assets" / "icicle_trap_32.png.b64"
HELPER = ROOT / "PatchManiac106.java"
EXPORTS = [
    "--add-exports", "java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED",
    "--add-exports", "java.base/jdk.internal.org.objectweb.asm.tree=ALL-UNNAMED",
]

def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: build_maniac_106.py input-1.0.105.jar output-1.0.106.jar")
    src, dst = map(Path, sys.argv[1:])
    if not src.is_file():
        raise SystemExit(f"Base JAR not found: {src}")
    if not HELPER.is_file() or not ASSET.is_file():
        raise SystemExit("PatchManiac106.java or icicle texture asset is missing")

    with zipfile.ZipFile(src) as z:
        bad = z.testzip()
        if bad:
            raise SystemExit(f"Base JAR is corrupt at {bad}")
        meta = z.read("META-INF/mods.toml").decode("utf-8")
        if 'version="1.0.105"' not in meta:
            raise SystemExit("Refusing to patch: expected exact base version 1.0.105")

    dst.parent.mkdir(parents=True, exist_ok=True)
    build_dir = dst.parent / "patcher"
    build_dir.mkdir(parents=True, exist_ok=True)
    icon_path = dst.parent / "icicle_trap_32.png"
    icon_path.write_bytes(base64.b64decode(ASSET.read_text(encoding="ascii").strip(), validate=True))

    subprocess.run(["javac", *EXPORTS, "-d", str(build_dir), str(HELPER)], check=True)
    subprocess.run(["java", *EXPORTS, "-cp", str(build_dir), "PatchManiac106",
                    str(src), str(dst), str(icon_path)], check=True)

    with zipfile.ZipFile(dst) as z:
        bad = z.testzip()
        if bad:
            raise SystemExit(f"Output JAR is corrupt at {bad}")
        meta = z.read("META-INF/mods.toml").decode("utf-8")
        if 'version="1.0.106"' not in meta:
            raise SystemExit("Output JAR does not report version 1.0.106")
        required = [
            "assets/maniacgamemod/textures/item/icicle_trap.png",
            "assets/maniacgamemod/textures/gui/ability_freeze.png",
            "com/maniacgamemod/item/YetiSwordSupplier.class",
        ]
        missing = [p for p in required if p not in z.namelist()]
        if missing:
            raise SystemExit("Output JAR misses entries: " + ", ".join(missing))

    def javap(class_name):
        return subprocess.check_output(["javap", "-classpath", str(dst), "-c", "-p", class_name],
                                       text=True, encoding="utf-8", errors="replace")
    gui = javap("com.maniacgamemod.client.ManiacGuiUtils")
    if "drawLiquidGlassBackdrop" not in gui or "0: return" not in gui.split("drawLiquidGlassBackdrop", 1)[1].split("drawLiquidGlassWindow", 1)[0]:
        raise SystemExit("Fullscreen backdrop is not disabled")
    blur = javap("com.maniacgamemod.client.ManiacUiBlurEvents")
    if "isManiacScreen" not in blur or "0: iconst_0" not in blur.split("isManiacScreen", 1)[1].split("private static void enable", 1)[0]:
        raise SystemExit("Default Minecraft blur is still enabled")
    client = javap("com.maniacgamemod.ManiacGameMod$ClientEvents")
    if "getYetiAbilityIcon" not in client or "addYetiAbilityLabel" not in client:
        raise SystemExit("Yeti ability HUD patch is missing")
    game = javap("com.maniacgamemod.ManiacGameMod")
    if "ModItems.YETI_SWORD" not in game or "giveYetiEquipment" not in game:
        raise SystemExit("Direct Yeti sword assignment patch is missing")
    supplier = javap("com.maniacgamemod.item.YetiSwordSupplier")
    if "net/minecraft/world/item/SwordItem" not in supplier:
        raise SystemExit("Yeti sword is not backed by SwordItem")

    digest = hashlib.sha256(dst.read_bytes()).hexdigest()
    print(f"MANIAC 1.0.106 built: {dst}")
    print(f"Size: {dst.stat().st_size} bytes")
    print(f"SHA-256: {digest}")

if __name__ == "__main__":
    main()
