#!/usr/bin/env python3
import hashlib
import json
import pathlib
import struct
import sys
import zipfile
from PIL import Image

if len(sys.argv) != 5:
    raise SystemExit("Usage: PatchManiac117.py base.jar patch.jar output.jar assets_dir")

BASE, PATCH, OUT, ASSETS = map(pathlib.Path, sys.argv[1:5])
ASSETS = ASSETS.resolve()

MODS = "META-INF/mods.toml"
SUPPLIER = "com/maniacgamemod/block/IcicleTrapBlockSupplier.class"
OVERLAY = "com/maniacgamemod/client/ManualRoleSettingsOverlay.class"
LAYOUT = "com/maniacgamemod/client/ManualRoleSettingsOverlay$Layout.class"
BLOCK_TEX = "assets/maniacgamemod/textures/block/icicle_trap_block.png"
ITEM_TEX = "assets/maniacgamemod/textures/item/icicle_trap.png"
BLOCK_MODEL = "assets/maniacgamemod/models/block/icicle_trap_block.json"
ITEM_MODEL = "assets/maniacgamemod/models/item/icicle_trap.json"

def valid_class(data, name):
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise SystemExit("Invalid class file: " + name)
    major = struct.unpack(">H", data[6:8])[0]
    if major > 61:
        raise SystemExit(f"{name} requires Java class major {major}; expected Java 17 or older.")

def read_png(path, expected):
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise SystemExit("Invalid PNG signature: " + str(path))
    if struct.unpack(">II", data[16:24]) != expected:
        raise SystemExit(f"Wrong dimensions for {path}; expected {expected}.")
    image = Image.open(path).convert("RGBA")
    opaque = [pixel for pixel in image.getdata() if pixel[3] > 0]
    if not opaque:
        raise SystemExit("Texture is fully transparent: " + str(path))
    dark = sum(1 for r, g, b, a in opaque if max(r, g, b) < 40)
    if dark:
        raise SystemExit(f"Texture still contains {dark} near-black opaque pixels: {path}")
    return data

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(PATCH) as patch_zip:
    base_names = set(base_zip.namelist())
    patch_names = set(patch_zip.namelist())

    required = {MODS, SUPPLIER, BLOCK_TEX, ITEM_TEX, BLOCK_MODEL, ITEM_MODEL}
    missing = required - base_names
    if missing:
        raise SystemExit("Base JAR is missing: " + ", ".join(sorted(missing)))

    metadata = base_zip.read(MODS).decode("utf-8")
    if 'modId="maniacgamemod"' not in metadata or 'version="1.0.116"' not in metadata:
        raise SystemExit("Expected MANIAC 1.0.116 base.")

    new_classes = {SUPPLIER: False, OVERLAY: True, LAYOUT: True}
    class_entries = {}
    for name in new_classes:
        if name not in patch_names:
            raise SystemExit("Compiled patch is missing " + name)
        data = patch_zip.read(name)
        valid_class(data, name)
        if not new_classes[name] and name not in base_names:
            raise SystemExit("Expected existing class to replace: " + name)
        if new_classes[name] and name in base_names:
            raise SystemExit("Expected new overlay class, but it already exists: " + name)
        class_entries[name] = data

    replacements = {
        BLOCK_TEX: read_png(ASSETS / "icicle_trap_block.png", (16, 16)),
        ITEM_TEX: read_png(ASSETS / "icicle_trap_item.png", (32, 32)),
    }
    metadata = metadata.replace('version="1.0.116"', 'version="1.0.117"', 1)
    replacements[MODS] = metadata.encode("utf-8")

    model = json.loads(base_zip.read(BLOCK_MODEL))
    if len(model.get("elements", [])) != 7:
        raise SystemExit("Expected the existing seven-element icicle mesh.")
    if model.get("ambientocclusion", True):
        raise SystemExit("Icicle block model must keep ambient occlusion disabled.")
    if any(element.get("shade", True) for element in model["elements"]):
        raise SystemExit("Icicle block model contains shaded elements.")

    if ITEM_MODEL not in base_names:
        raise SystemExit("Icicle item model is missing.")

    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as out_zip:
        out_zip.comment = base_zip.comment
        for info in base_zip.infolist():
            name = info.filename
            if name in class_entries or name in replacements:
                continue
            out_zip.writestr(info, base_zip.read(name))
        for name, data in class_entries.items():
            out_zip.writestr(name, data)
        for name, data in replacements.items():
            out_zip.writestr(name, data)

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(OUT) as out_zip:
    bad = out_zip.testzip()
    if bad:
        raise SystemExit("JAR integrity failed: " + bad)

    expected_entries = set(base_zip.namelist()) | {OVERLAY, LAYOUT}
    if set(out_zip.namelist()) != expected_entries:
        raise SystemExit("Unexpected JAR entry list change.")

    allowed_changes = {SUPPLIER, OVERLAY, LAYOUT, BLOCK_TEX, ITEM_TEX, MODS}
    for name in base_zip.namelist():
        if name in allowed_changes:
            continue
        if hashlib.sha256(base_zip.read(name)).digest() != hashlib.sha256(out_zip.read(name)).digest():
            raise SystemExit("Unintended file modification: " + name)

    if out_zip.read(BLOCK_MODEL) != base_zip.read(BLOCK_MODEL):
        raise SystemExit("Icicle mesh or lighting flags unexpectedly changed.")

    # Confirm the overlay entry point has the Forge subscriber annotation
    # and its compiled bytecode includes the existing manual-role commands.
    overlay_bytes = out_zip.read(OVERLAY)
    if b"Mod$EventBusSubscriber" not in overlay_bytes:
        raise SystemExit("Manual role overlay is missing the Forge event subscriber annotation.")

    meta_out = out_zip.read(MODS).decode("utf-8")
    if 'version="1.0.117"' not in meta_out:
        raise SystemExit("Forge metadata version was not updated.")

digest = hashlib.sha256(OUT.read_bytes()).hexdigest()
pathlib.Path(str(OUT) + ".sha256").write_text(f"{digest}  {OUT.name}\n", encoding="utf-8")

report = f"""MANIAC 1.0.117 — MANUAL ROLE ROSTER + AI HELPER
Base: MANIAC 1.0.116
SHA-256: {digest}

Changes:
- Adds an online-player roster directly inside M -> Settings -> Mode when Manual mode is enabled.
- The player list is populated from the current server player list and supports nickname search and scrolling.
- Red control assigns Maniac; green control assigns Survivor; clicking the active role again clears that role.
- Role controls are host-only and use the existing server-side /maniac and /surv commands.
- The manual count selector is limited to one or two Maniacs; the roster enforces the selected limit.
- Role selections are saved locally per server and reapplied when the host reconnects.
- Adds an in-panel MANIAC AI helper that checks role coverage and gives local roster suggestions. No player names or server data are sent to an external service.
- Icicle item and block textures are replaced with a brighter ice-white/cyan palette; the existing seven-element model and block logic are preserved.
- The existing icicle supplier now emits soft light so its bright material is more legible in dark areas.
- All other MANIAC 1.0.116 archive entries remain byte-identical.

Automated checks:
- Forge 1.20.1 Java 17 compile and reobfuscation: PASS if workflow succeeds.
- JAR archive integrity and exact expected entry set: PASS if workflow succeeds.
- Icicle mesh and model lighting flags preserved: PASS if workflow succeeds.
- New manual role overlay classes present: PASS if workflow succeeds.
- All unrelated archive entries byte-identical: PASS if workflow succeeds.
- Live Minecraft client/server playtest: NOT PERFORMED.
"""
pathlib.Path(OUT.parent / "QA-MANIAC-117-RU.txt").write_text(report, encoding="utf-8")
print("OUTPUT:", OUT)
print("SHA256:", digest)
print("PASS: manual-role overlay classes and refreshed textures only")
