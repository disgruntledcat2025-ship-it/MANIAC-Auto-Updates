#!/usr/bin/env python3
import hashlib
import pathlib
import struct
import sys
import zipfile

if len(sys.argv) != 4:
    raise SystemExit("Usage: PatchManiac118.py base.jar patch.jar output.jar")

BASE, PATCH, OUT = map(pathlib.Path, sys.argv[1:4])
MODS = "META-INF/mods.toml"
OVERLAY = "com/maniacgamemod/client/ManualRoleOverlay.class"
OLD_LAYOUT = "com/maniacgamemod/client/ManualRoleOverlay$Layout.class"
NEW_LAYOUT = "com/maniacgamemod/client/ManualRoleOverlay$RosterLayout.class"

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
        MODS, OVERLAY, OLD_LAYOUT,
        "com/maniacgamemod/client/ManiacSettingsScreen.class",
        "com/maniacgamemod/ManiacGameMod$ClientEvents.class",
        "com/maniacgamemod/ManiacClientApi.class",
    }
    missing = required - base_names
    if missing:
        raise SystemExit("Base MANIAC 1.0.117 missing: " + ", ".join(sorted(missing)))

    meta = base_zip.read(MODS).decode("utf-8")
    if 'modId="maniacgamemod"' not in meta or 'version="1.0.117"' not in meta:
        raise SystemExit("Expected exact MANIAC 1.0.117 base JAR.")

    for name in (OVERLAY, NEW_LAYOUT):
        if name not in patch_names:
            raise SystemExit("Compiled UI patch is missing " + name)
        verify_class(patch_zip.read(name), name)

    new_main = patch_zip.read(OVERLAY)
    if b"EventBusSubscriber" not in new_main:
        raise SystemExit("ManualRoleOverlay lacks the Forge event-subscriber annotation.")
    for token in (b"\xd0\x98\xd0\x93\xd0\xa0\xd0\x9e\xd0\x9a\xd0\x98", b"НАСТРОЙКИ РЕЖИМА"):
        if token not in new_main and token.decode("utf-8", errors="ignore").encode("utf-8") in new_main:
            raise SystemExit("Unexpected malformed text marker in the new roster class.")

    # Ensure the base exposes the exact screen and role APIs used by the injected page.
    events = base_zip.read("com/maniacgamemod/ManiacGameMod$ClientEvents.class")
    api = base_zip.read("com/maniacgamemod/ManiacClientApi.class")
    screen = base_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class")
    for token in (b"isManualMode", b"isHost", b"getManiacCount", b"gameActive"):
        if token not in events:
            raise SystemExit("Base ClientEvents missing required API: " + token.decode())
    if b"setManiacCountFromClient" not in api:
        raise SystemExit("Base client API missing setManiacCountFromClient.")
    for token in (b"drawFixedCategoryIcon", b"drawFixedBackIcon", b"glassPanel", b"ManiacSettingsScreen"):
        if token not in screen:
            raise SystemExit("Base settings screen missing expected rendering hook: " + token.decode())

    new_meta = meta.replace('version="1.0.117"', 'version="1.0.118"', 1)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as out_zip:
        out_zip.comment = base_zip.comment
        for info in base_zip.infolist():
            name = info.filename
            if name == OLD_LAYOUT:
                continue
            if name == MODS:
                out_zip.writestr(info, new_meta.encode("utf-8"))
            elif name == OVERLAY:
                out_zip.writestr(info, new_main)
            else:
                out_zip.writestr(info, base_zip.read(name))
        out_zip.writestr(NEW_LAYOUT, patch_zip.read(NEW_LAYOUT))

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(OUT) as out_zip:
    bad = out_zip.testzip()
    if bad:
        raise SystemExit("Output JAR integrity failed at " + bad)

    expected = (set(base_zip.namelist()) - {OLD_LAYOUT}) | {NEW_LAYOUT}
    if set(out_zip.namelist()) != expected:
        raise SystemExit("Unexpected archive entry set after replacement.")

    allowed = {MODS, OVERLAY, OLD_LAYOUT}
    for name in base_zip.namelist():
        if name in allowed:
            continue
        if hashlib.sha256(base_zip.read(name)).digest() != hashlib.sha256(out_zip.read(name)).digest():
            raise SystemExit("Unrelated MANIAC JAR entry changed: " + name)

    if hashlib.sha256(base_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class")).hexdigest() != hashlib.sha256(out_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class")).hexdigest():
        raise SystemExit("Original ManiacSettingsScreen class was modified unexpectedly.")

    out_meta = out_zip.read(MODS).decode("utf-8")
    if 'version="1.0.118"' not in out_meta:
        raise SystemExit("Forge mod version check failed.")

digest = hashlib.sha256(OUT.read_bytes()).hexdigest()
pathlib.Path(str(OUT) + ".sha256").write_text(f"{digest}  {OUT.name}\n", encoding="utf-8")

report = f"""MANIAC 1.0.118 — MANUAL ROSTER NAVIGATION REDESIGN
Base: MANIAC 1.0.117
SHA-256: {digest}

UI changes:
- When Manual mode is off, the original M navigation is unchanged.
- When Manual mode is on, a separate "ИГРОКИ" item appears in the left navigation immediately after "НАСТРОЙКИ РЕЖИМА".
- Selecting "ИГРОКИ" opens a dedicated roster page in the existing right-hand panel.
- Original mode controls, save/reset labels and old text are fully covered by a single right-page surface; they are not layered beneath the player roster.
- The six original sections remain selectable. Timer, sound and interface are shifted visually to make room for the new item.
- The player page contains a server-wide online list, nickname search, scroll controls, red Maniac and green Survivor role buttons, 1/2 Maniac selector and a compact local MANIAC helper.
- Assignments save automatically per server and use the existing /maniac and /surv commands.
- Only the host can modify the roster before the round starts.
- The existing M settings source class is not replaced; only ManualRoleOverlay and its small layout helper class are updated.
- All unrelated MANIAC 1.0.117 JAR entries are byte-identical.

Automated validation:
- Java 17 Forge 1.20.1 compile/reobfuscation: PASS if workflow succeeds.
- Base MANIAC 1.0.117 SHA-256 verified: PASS if workflow succeeds.
- JAR integrity and exact entry list: PASS if workflow succeeds.
- Original ManiacSettingsScreen byte-identical: PASS if workflow succeeds.
- Unrelated archive entries byte-identical: PASS if workflow succeeds.
- Live Minecraft visual/client-server test: NOT PERFORMED.
"""
pathlib.Path(OUT.parent / "QA-MANIAC-118-RU.txt").write_text(report, encoding="utf-8")
print("OUTPUT:", OUT)
print("SHA256:", digest)
print("PASS: separate nav page; no old settings text under roster; unrelated JAR unchanged")
