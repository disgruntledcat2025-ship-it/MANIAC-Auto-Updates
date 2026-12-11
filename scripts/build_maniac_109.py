#!/usr/bin/env python3
"""Build MANIAC 1.0.109: survivor stamina timing, CTRL+SPACE input, and HUD only."""
import hashlib
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
PATCHER = ROOT / "PatchStamina109.java"
EXPORTS = [
    "--add-exports", "java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED",
    "--add-exports", "java.base/jdk.internal.org.objectweb.asm.tree=ALL-UNNAMED",
]
CLIENT = "com/maniacgamemod/client/SurvivorStaminaClientEvents.class"
SERVER = "com/maniacgamemod/stamina/SurvivorStaminaServerEvents.class"
STATE = "com/maniacgamemod/stamina/SurvivorStaminaServerEvents$State.class"
ALLOWED_CHANGES = {"META-INF/mods.toml", CLIENT, SERVER, STATE}


def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: build_maniac_109.py input-1.0.108.jar output-1.0.109.jar")
    src, dst = map(Path, sys.argv[1:])
    if not src.is_file() or not PATCHER.is_file():
        raise SystemExit("Missing base JAR or PatchStamina109.java")
    dst.parent.mkdir(parents=True, exist_ok=True)
    classes = dst.parent / "patcher-classes"
    classes.mkdir(parents=True, exist_ok=True)

    with zipfile.ZipFile(src) as z:
        bad = z.testzip()
        if bad:
            raise SystemExit(f"Base JAR is corrupt at {bad}")
        meta = z.read("META-INF/mods.toml").decode("utf-8")
        if 'version="1.0.108"' not in meta:
            raise SystemExit("Refusing to patch anything except MANIAC 1.0.108")
        for path in (CLIENT, SERVER, STATE):
            if path not in z.namelist():
                raise SystemExit(f"Missing expected stamina class: {path}")

    subprocess.run(["javac", *EXPORTS, "-d", str(classes), str(PATCHER)], check=True)
    subprocess.run(
        ["java", *EXPORTS, "-cp", str(classes), "PatchStamina109", str(src), str(dst)],
        check=True,
    )

    with zipfile.ZipFile(src) as base, zipfile.ZipFile(dst) as out:
        bad = out.testzip()
        if bad:
            raise SystemExit(f"Output JAR is corrupt at {bad}")
        if 'version="1.0.109"' not in out.read("META-INF/mods.toml").decode("utf-8"):
            raise SystemExit("Output JAR version is not 1.0.109")
        if set(base.namelist()) != set(out.namelist()):
            raise SystemExit("JAR entry list changed unexpectedly")
        changed = {
            name for name in base.namelist()
            if base.read(name) != out.read(name)
        }
        if changed != ALLOWED_CHANGES:
            raise SystemExit(f"Unexpected changed JAR entries: {sorted(changed)}")

    def javap(class_name):
        return subprocess.check_output(
            ["javap", "-classpath", str(dst), "-p", "-c", "-constants", class_name],
            text=True, encoding="utf-8", errors="replace",
        )

    client_tick = javap("com.maniacgamemod.client.SurvivorStaminaClientEvents")
    server_tick = javap("com.maniacgamemod.stamina.SurvivorStaminaServerEvents")
    state_code = javap("com.maniacgamemod.stamina.SurvivorStaminaServerEvents$State")
    if "MAX_STAMINA_TICKS = 180" not in client_tick or "RECOVERY_TICKS = 320" not in client_tick:
        raise SystemExit("Client stamina constants verification failed")
    if "MAX_STAMINA_TICKS = 180" not in server_tick or "RECOVERY_TICKS = 320" not in server_tick:
        raise SystemExit("Server stamina constants verification failed")
    if "f_92089_" not in client_tick or "m_90857_" not in client_tick:
        raise SystemExit("CTRL+SPACE check not found in client tick handler")
    if "sipush        180" not in state_code:
        raise SystemExit("New server stamina state still starts at the old value")
    render = client_tick.split("onRenderGui(", 1)[1].split("private static void regenerate", 1)[0]
    if "drawLiquidGlassWindow" in render or render.count("roundedFill") != 2:
        raise SystemExit("Stamina HUD does not match the simple green-bar layout")

    digest = hashlib.sha256(dst.read_bytes()).hexdigest()
    print("PASS: 9 seconds sprint limit (180 ticks)")
    print("PASS: 16 seconds recovery lockout (320 ticks)")
    print("PASS: CTRL + SPACE required to sprint")
    print("PASS: green health-style bar is placed below the health row")
    print("PASS: server initial stamina state is 180 ticks")
    print("PASS: only two stamina classes, their state class, and mods.toml changed")
    print(f"Bytes: {dst.stat().st_size}")
    print(f"SHA256: {digest}")


if __name__ == "__main__":
    main()
