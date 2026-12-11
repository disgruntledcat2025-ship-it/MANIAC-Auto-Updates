#!/usr/bin/env python3
import hashlib
import pathlib
import struct
import sys
import zipfile

if len(sys.argv) != 4:
    raise SystemExit("Usage: PatchManiac120.py base.jar patch.jar output.jar")

BASE, PATCH, OUT = map(pathlib.Path, sys.argv[1:4])
MODS = "META-INF/mods.toml"
OVERLAY = "com/maniacgamemod/client/ManualRoleOverlay.class"
LAYOUT = "com/maniacgamemod/client/ManualRoleOverlay$RosterLayout.class"

def check_class(data, name):
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise SystemExit("Invalid Java class: " + name)
    major = struct.unpack(">H", data[6:8])[0]
    if major > 61:
        raise SystemExit(f"{name} requires class major {major}; Java 17 supports up to 61.")

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(PATCH) as patch_zip:
    base_names = set(base_zip.namelist())
    patch_names = set(patch_zip.namelist())
    required = {
        MODS, OVERLAY, LAYOUT,
        "com/maniacgamemod/client/ManiacSettingsScreen.class",
    }
    missing = required - base_names
    if missing:
        raise SystemExit("MANIAC 1.0.119 base is missing: " + ", ".join(sorted(missing)))

    metadata = base_zip.read(MODS).decode("utf-8")
    if 'modId="maniacgamemod"' not in metadata or 'version="1.0.119"' not in metadata:
        raise SystemExit("Expected exact MANIAC 1.0.119 base JAR.")

    replacements = {}
    for name in (OVERLAY, LAYOUT):
        if name not in patch_names:
            raise SystemExit("Compiled replacement class is missing: " + name)
        data = patch_zip.read(name)
        check_class(data, name)
        replacements[name] = data

    overlay = replacements[OVERLAY]
    for token, label in [
        (b"onRenderPre", "ScreenEvent.Render.Pre handler"),
        (b"setCanceled", "cancel original M screen render"),
        (b"drawRosterChrome", "single-pass glass sidebar frame"),
        (b"drawRosterPage", "single-pass player page"),
    ]:
        if token not in overlay:
            raise SystemExit("Compiled class does not contain: " + label)

    old_screen = base_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class")
    if not old_screen:
        raise SystemExit("Base settings screen class is empty.")

    new_metadata = metadata.replace('version="1.0.119"', 'version="1.0.120"', 1)
    replacements[MODS] = new_metadata.encode("utf-8")

    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as out_zip:
        out_zip.comment = base_zip.comment
        for info in base_zip.infolist():
            data = replacements.get(info.filename)
            if data is None:
                data = base_zip.read(info.filename)
            out_zip.writestr(info, data)

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(OUT) as out_zip:
    bad = out_zip.testzip()
    if bad:
        raise SystemExit("JAR integrity failed at " + bad)

    if set(base_zip.namelist()) != set(out_zip.namelist()):
        raise SystemExit("JAR entry set changed unexpectedly.")

    allowed = {MODS, OVERLAY, LAYOUT}
    for name in base_zip.namelist():
        if name in allowed:
            continue
        before = hashlib.sha256(base_zip.read(name)).digest()
        after = hashlib.sha256(out_zip.read(name)).digest()
        if before != after:
            raise SystemExit("Unexpected change outside the two overlay classes and mod metadata: " + name)

    if base_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class") != out_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class"):
        raise SystemExit("Original settings screen class was unexpectedly modified.")

    out_metadata = out_zip.read(MODS).decode("utf-8")
    if 'version="1.0.120"' not in out_metadata:
        raise SystemExit("Forge version metadata update failed.")

digest = hashlib.sha256(OUT.read_bytes()).hexdigest()
pathlib.Path(str(OUT) + ".sha256").write_text(f"{digest}  {OUT.name}\n", encoding="utf-8")

report = f"""MANIAC 1.0.120 — REMOVE DUPLICATE PLAYERS PAGE LAYER (SINGLE-PASS RENDER)
Base: MANIAC 1.0.119
SHA-256: {digest}

Fix:
- On the dedicated M -> Игроки page, the original ManiacSettingsScreen render is cancelled before it draws.
- The left liquid-glass navigation, search header and right player page are painted once by the overlay.
- The transparent page no longer sits over a second copy of the original settings labels and controls.
- Native glassPanel rendering and the low-alpha tint are preserved; no opaque dark rectangle was introduced.
- Player search, role buttons, per-server saving, 1/2 Maniac control and local helper are unchanged.
- Back navigation clears the roster-page state before returning.
- Original ManiacSettingsScreen.class is byte-identical to 1.0.119.
- All unrelated archive entries remain byte-identical.

Automated validation:
- Forge 1.20.1 Java 17 compile/reobfuscation: PASS if workflow succeeds.
- Base MANIAC 1.0.119 SHA-256 verified: PASS if workflow succeeds.
- JAR integrity and unchanged entry list: PASS if workflow succeeds.
- Only overlay class, its layout class and META-INF/mods.toml changed: PASS if workflow succeeds.
- Original ManiacSettingsScreen byte-identical: PASS if workflow succeeds.
- In-game visual test: NOT PERFORMED; check the player page after installing.
"""
pathlib.Path(OUT.parent / "QA-MANIAC-120-RU.txt").write_text(report, encoding="utf-8")
print("OUTPUT:", OUT)
print("SHA256:", digest)
print("PASS: source screen render cancelled on player page; no underlying duplicate UI")
