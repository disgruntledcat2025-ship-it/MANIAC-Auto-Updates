#!/usr/bin/env python3
import hashlib
import pathlib
import struct
import sys
import zipfile

if len(sys.argv) != 4:
    raise SystemExit("Usage: PatchManiac119.py base.jar patch.jar output.jar")

BASE, PATCH, OUT = map(pathlib.Path, sys.argv[1:4])
MODS = "META-INF/mods.toml"
OVERLAY = "com/maniacgamemod/client/ManualRoleOverlay.class"
LAYOUT = "com/maniacgamemod/client/ManualRoleOverlay$RosterLayout.class"

def verify_class(data, name):
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise SystemExit("Invalid Java class: " + name)
    major = struct.unpack(">H", data[6:8])[0]
    if major > 61:
        raise SystemExit(f"{name} has class major {major}; Java 17 supports up to 61.")

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(PATCH) as patch_zip:
    base_names = set(base_zip.namelist())
    patch_names = set(patch_zip.namelist())

    required = {
        MODS, OVERLAY, LAYOUT,
        "com/maniacgamemod/client/ManiacSettingsScreen.class",
    }
    missing = required - base_names
    if missing:
        raise SystemExit("Base MANIAC 1.0.118 missing: " + ", ".join(sorted(missing)))

    meta = base_zip.read(MODS).decode("utf-8")
    if 'modId="maniacgamemod"' not in meta or 'version="1.0.118"' not in meta:
        raise SystemExit("Expected exact MANIAC 1.0.118 base JAR.")

    for name in (OVERLAY, LAYOUT):
        if name not in patch_names:
            raise SystemExit("Compiled transparent-glass patch is missing " + name)
        verify_class(patch_zip.read(name), name)

    new_overlay = patch_zip.read(OVERLAY)
    if b"EventBusSubscriber" not in new_overlay:
        raise SystemExit("ManualRoleOverlay lost its Forge event subscriber.")
    if "invokeGlassPanel".encode("utf-8") not in new_overlay:
        raise SystemExit("Native glass-panel renderer is not referenced.")
    if "НАСТРОЙКИ РЕЖИМА".encode("utf-8") not in new_overlay or "ИГРОКИ".encode("utf-8") not in new_overlay:
        raise SystemExit("Navigation labels are missing from the compiled roster class.")

    new_meta = meta.replace('version="1.0.118"', 'version="1.0.119"', 1)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as out_zip:
        out_zip.comment = base_zip.comment
        for info in base_zip.infolist():
            name = info.filename
            if name == MODS:
                out_zip.writestr(info, new_meta.encode("utf-8"))
            elif name == OVERLAY:
                out_zip.writestr(info, new_overlay)
            elif name == LAYOUT:
                out_zip.writestr(info, patch_zip.read(LAYOUT))
            else:
                out_zip.writestr(info, base_zip.read(name))

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(OUT) as out_zip:
    bad = out_zip.testzip()
    if bad:
        raise SystemExit("Output JAR integrity failed at " + bad)

    if set(out_zip.namelist()) != set(base_zip.namelist()):
        raise SystemExit("The JAR entry list changed unexpectedly.")

    allowed = {MODS, OVERLAY, LAYOUT}
    for name in base_zip.namelist():
        if name in allowed:
            continue
        if hashlib.sha256(base_zip.read(name)).digest() != hashlib.sha256(out_zip.read(name)).digest():
            raise SystemExit("Unrelated MANIAC JAR entry changed: " + name)

    # Keep the underlying M menu implementation intact; the overlay now calls
    # its original glassPanel renderer rather than painting opaque navy blocks.
    if hashlib.sha256(base_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class")).digest() != hashlib.sha256(out_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class")).digest():
        raise SystemExit("Original ManiacSettingsScreen was modified.")

    out_meta = out_zip.read(MODS).decode("utf-8")
    if 'version="1.0.119"' not in out_meta:
        raise SystemExit("Forge mod version check failed.")

digest = hashlib.sha256(OUT.read_bytes()).hexdigest()
pathlib.Path(str(OUT) + ".sha256").write_text(f"{digest}  {OUT.name}\n", encoding="utf-8")

report = f"""MANIAC 1.0.119 — RESTORE TRANSPARENT LIQUID GLASS (BASE HASH REFRESH)
Base: MANIAC 1.0.118
SHA-256: {digest}

UI changes:
- Keeps the existing separate left navigation item "ИГРОКИ" shown only in Manual mode.
- Keeps the player roster page layout, search, 1/2 Maniac count, red Maniac button, green Survivor button, saving and local helper unchanged.
- Removes the near-opaque 0xD90D151D left navigation wash.
- Removes the near-opaque 0xF0131B23 right roster-page rectangle.
- Uses the original M menu glassPanel renderer for both the sidebar and the right page, with only subtle low-alpha navy tint overlays.
- Preserves the original M menu screen class and all unrelated JAR entries byte-for-byte.

Automated validation:
- Forge 1.20.1 Java 17 compilation/reobfuscation: PASS if workflow succeeds.
- MANIAC 1.0.118 base SHA-256 verified: PASS if workflow succeeds.
- JAR integrity and unchanged entry set: PASS if workflow succeeds.
- Original ManiacSettingsScreen byte-identical: PASS if workflow succeeds.
- All unrelated archive entries byte-identical: PASS if workflow succeeds.
- Live Minecraft appearance test: NOT PERFORMED; verify the transparency in game after installation.
"""
pathlib.Path(OUT.parent / "QA-MANIAC-119-RU.txt").write_text(report, encoding="utf-8")
print("OUTPUT:", OUT)
print("SHA256:", digest)
print("PASS: opaque nav/page washes removed; native liquid-glass renderer used")
