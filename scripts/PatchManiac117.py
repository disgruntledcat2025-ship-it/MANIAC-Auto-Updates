#!/usr/bin/env python3
import hashlib
import pathlib
import struct
import sys
import zipfile

if len(sys.argv) != 4:
    raise SystemExit("Usage: PatchManiac117.py base.jar patch.jar output.jar")

BASE, PATCH, OUT = map(pathlib.Path, sys.argv[1:4])
MODS = "META-INF/mods.toml"
OVERLAY = "com/maniacgamemod/client/ManualRoleOverlay.class"
LAYOUT = "com/maniacgamemod/client/ManualRoleOverlay$Layout.class"

def verify_class(data, name):
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise SystemExit("Invalid Java class file: " + name)
    major = struct.unpack(">H", data[6:8])[0]
    if major > 61:
        raise SystemExit(f"{name} uses class major {major}; Java 17 supports up to 61.")

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(PATCH) as patch_zip:
    base_names = set(base_zip.namelist())
    patch_names = set(patch_zip.namelist())
    required = {
        MODS,
        "com/maniacgamemod/client/ManiacSettingsScreen.class",
        "com/maniacgamemod/ManiacGameMod$ClientEvents.class",
        "com/maniacgamemod/ManiacClientApi.class",
    }
    missing = required - base_names
    if missing:
        raise SystemExit("The published base JAR is missing: " + ", ".join(sorted(missing)))

    metadata = base_zip.read(MODS).decode("utf-8")
    if 'modId="maniacgamemod"' not in metadata or 'version="1.0.116"' not in metadata:
        raise SystemExit("Expected the exact published MANIAC 1.0.116 base.")

    class_entries = {}
    for name in (OVERLAY, LAYOUT):
        if name not in patch_names:
            raise SystemExit("Compiled patch is missing: " + name)
        if name in base_names:
            raise SystemExit("Refusing to overwrite an existing MANIAC class: " + name)
        data = patch_zip.read(name)
        verify_class(data, name)
        class_entries[name] = data

    client_events = base_zip.read("com/maniacgamemod/ManiacGameMod$ClientEvents.class")
    client_api = base_zip.read("com/maniacgamemod/ManiacClientApi.class")
    settings_screen = base_zip.read("com/maniacgamemod/client/ManiacSettingsScreen.class")
    if b"isManualMode" not in client_events or b"isHost" not in client_events or b"getManiacCount" not in client_events:
        raise SystemExit("Current ClientEvents lacks the manual-mode/host/count hooks.")
    if b"setManiacCountFromClient" not in client_api:
        raise SystemExit("Current client API lacks setManiacCountFromClient.")
    for token in (b"drawGameModeRow", b"glassPanel", b"saveAllSettings", b"maniacCount", b"selected"):
        if token not in settings_screen:
            raise SystemExit("Current settings screen lacks expected hook: " + token.decode())

    metadata = metadata.replace('version="1.0.116"', 'version="1.0.117"', 1)
    replacements = {MODS: metadata.encode("utf-8")}

    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as out_zip:
        out_zip.comment = base_zip.comment
        for info in base_zip.infolist():
            if info.filename in replacements:
                out_zip.writestr(info, replacements[info.filename])
            else:
                out_zip.writestr(info, base_zip.read(info.filename))
        for name, data in class_entries.items():
            out_zip.writestr(name, data)

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(OUT) as out_zip:
    bad = out_zip.testzip()
    if bad:
        raise SystemExit("JAR integrity failed at " + bad)

    expected = set(base_zip.namelist()) | {OVERLAY, LAYOUT}
    if set(out_zip.namelist()) != expected:
        raise SystemExit("Unexpected JAR entry set.")

    for name in base_zip.namelist():
        if name == MODS:
            continue
        if hashlib.sha256(base_zip.read(name)).digest() != hashlib.sha256(out_zip.read(name)).digest():
            raise SystemExit("An unrelated MANIAC archive entry changed: " + name)

    out_meta = out_zip.read(MODS).decode("utf-8")
    if 'version="1.0.117"' not in out_meta:
        raise SystemExit("Forge mod version did not update.")

    overlay_bytes = out_zip.read(OVERLAY)
    if b"EventBusSubscriber" not in overlay_bytes:
        raise SystemExit("ManualRoleOverlay is missing its Forge event subscriber annotation.")

digest = hashlib.sha256(OUT.read_bytes()).hexdigest()
pathlib.Path(str(OUT) + ".sha256").write_text(f"{digest}  {OUT.name}\n", encoding="utf-8")

report = f"""MANIAC 1.0.117 — MANUAL PLAYER ROSTER + LOCAL AI HELPER
Base JAR: MANIAC 1.0.116
SHA-256: {digest}

Changes:
- The existing M -> Settings -> Mode page gains the online player roster only while Manual mode is active.
- The original left M category list and existing mode toggle remain in place.
- The roster is populated from the current server's online player list.
- Nickname search and scrolling are built into the right-hand settings panel.
- Red control assigns Maniac; green control assigns Survivor; clicking an active role removes it.
- Only the host can change roles; other players see a read-only list.
- The existing server commands /maniac add/remove and /surv add/remove are used.
- Maniac count is restricted in the UI to one or two.
- The host's assignments are saved locally per server and re-applied on reconnect.
- A local MANIAC assistant checks missing roles, Maniac count and the recommended player minimum for two Maniacs. No names or server data are sent externally.
- All unrelated MANIAC 1.0.116 JAR entries remain byte-identical.

Automated checks:
- Forge 1.20.1 Java 17 compile/reobfuscation: PASS if workflow succeeds.
- Exact MANIAC base-JAR SHA-256: PASS if workflow succeeds.
- JAR ZIP integrity and expected entry set: PASS if workflow succeeds.
- Required screen/client API hooks present in base: PASS if workflow succeeds.
- Unrelated base-JAR entries byte-identical: PASS if workflow succeeds.
- Full Minecraft client/server runtime test: NOT PERFORMED.
"""
pathlib.Path(OUT.parent / "QA-MANIAC-117-RU.txt").write_text(report, encoding="utf-8")
print("OUTPUT:", OUT)
print("SHA256:", digest)
print("PASS: manual roster classes added; unrelated base JAR entries unchanged")
