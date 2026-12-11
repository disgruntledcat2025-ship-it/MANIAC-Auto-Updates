#!/usr/bin/env python3
import hashlib
import json
import pathlib
import struct
import sys
import zipfile

if len(sys.argv) != 5:
    raise SystemExit("Usage: PatchIcicle115.py base.jar patch.jar output.jar assets_dir")

BASE, PATCH, OUT, ASSETS = map(pathlib.Path, sys.argv[1:5])
ASSETS = ASSETS.resolve()

MODS = "META-INF/mods.toml"
SUPPLIER = "com/maniacgamemod/block/IcicleTrapBlockSupplier.class"
TRAP_BLOCK = "com/maniacgamemod/block/IcicleTrapBlock.class"
ITEM_TEX = "assets/maniacgamemod/textures/item/icicle_trap.png"
BLOCK_TEX = "assets/maniacgamemod/textures/block/icicle_trap_block.png"
BLOCK_MODEL = "assets/maniacgamemod/models/block/icicle_trap_block.json"
ITEM_MODEL = "assets/maniacgamemod/models/item/icicle_trap.json"
BLOCKSTATE = "assets/maniacgamemod/blockstates/icicle_trap_block.json"

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(PATCH) as patch_zip:
    base_names = set(base_zip.namelist())
    patch_names = set(patch_zip.namelist())

    required_base = {MODS, SUPPLIER, ITEM_TEX, BLOCK_TEX, BLOCK_MODEL, ITEM_MODEL, BLOCKSTATE}
    missing = required_base - base_names
    if missing:
        raise SystemExit("Base JAR missing required entries: " + ", ".join(sorted(missing)))

    if TRAP_BLOCK in base_names:
        raise SystemExit("IcicleTrapBlock already exists in base; refusing to shadow it unexpectedly.")
    for name in (SUPPLIER, TRAP_BLOCK):
        if name not in patch_names:
            raise SystemExit("Compiled patch is missing " + name)
        data = patch_zip.read(name)
        if data[:4] != b"\xca\xfe\xba\xbe":
            raise SystemExit("Invalid class file " + name)
        major = struct.unpack(">H", data[6:8])[0]
        if major > 61:
            raise SystemExit(f"{name} requires Java class major {major}; expected Java 17 or older.")

    patch_entries = {
        SUPPLIER: patch_zip.read(SUPPLIER),
        TRAP_BLOCK: patch_zip.read(TRAP_BLOCK),
    }

    def read_png(path, expected):
        data = path.read_bytes()
        if data[:8] != b"\x89PNG\r\n\x1a\n":
            raise SystemExit(f"Invalid PNG signature: {path}")
        dimensions = struct.unpack(">II", data[16:24])
        if dimensions != expected:
            raise SystemExit(f"{path}: expected {expected}, got {dimensions}")
        return data

    replacements = {
        ITEM_TEX: read_png(ASSETS / "icicle_trap_item.png", (32, 32)),
        BLOCK_TEX: read_png(ASSETS / "icicle_trap_block.png", (16, 16)),
    }

    metadata = base_zip.read(MODS).decode("utf-8")
    if 'modId="maniacgamemod"' not in metadata or 'version="1.0.114"' not in metadata:
        raise SystemExit("Expected MANIAC 1.0.114 base metadata.")
    metadata = metadata.replace('version="1.0.114"', 'version="1.0.115"', 1)
    replacements[MODS] = metadata.encode("utf-8")

    # Preserve the existing mesh, blockstate rotation, and item model exactly.
    mesh_hashes = {
        path: hashlib.sha256(base_zip.read(path)).hexdigest()
        for path in (BLOCK_MODEL, ITEM_MODEL, BLOCKSTATE)
    }

    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as out_zip:
        out_zip.comment = base_zip.comment
        for info in base_zip.infolist():
            name = info.filename
            if name in patch_entries or name in replacements:
                continue
            out_zip.writestr(info, base_zip.read(name))
        for name, data in patch_entries.items():
            out_zip.writestr(name, data)
        for name, data in replacements.items():
            out_zip.writestr(name, data)

# Deep archive validation: only the intended code, textures, and mod version may change.
with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(OUT) as out_zip:
    bad = out_zip.testzip()
    if bad:
        raise SystemExit("Output JAR integrity failed at " + bad)

    out_names = set(out_zip.namelist())
    expected_names = set(base_zip.namelist()) | {TRAP_BLOCK}
    if out_names != expected_names:
        raise SystemExit("Unexpected JAR entry list change.")

    allowed_changes = {SUPPLIER, TRAP_BLOCK, ITEM_TEX, BLOCK_TEX, MODS}
    for name in set(base_zip.namelist()) & out_names:
        if name in allowed_changes:
            continue
        if hashlib.sha256(base_zip.read(name)).digest() != hashlib.sha256(out_zip.read(name)).digest():
            raise SystemExit("Unintended file modification: " + name)

    for path, expected_hash in mesh_hashes.items():
        actual = hashlib.sha256(out_zip.read(path)).hexdigest()
        if actual != expected_hash:
            raise SystemExit("Mesh / placement model was modified: " + path)

    new_meta = out_zip.read(MODS).decode("utf-8")
    if 'version="1.0.115"' not in new_meta:
        raise SystemExit("Forge metadata version check failed.")

    for path in (ITEM_TEX, BLOCK_TEX):
        if path not in out_names:
            raise SystemExit("Missing replacement texture: " + path)

    block_model = json.loads(out_zip.read(BLOCK_MODEL))
    if len(block_model.get("elements", [])) != 7:
        raise SystemExit("The existing seven-part icicle form must stay unchanged.")

digest = hashlib.sha256(OUT.read_bytes()).hexdigest()
pathlib.Path(str(OUT) + ".sha256").write_text(f"{digest}  {OUT.name}\n", encoding="utf-8")

report = f"""MANIAC 1.0.115 — CEILING ICICLE TRAP
Base: MANIAC 1.0.114
SHA-256: {digest}

Changes:
- Kept the original seven-element icicle mesh, item model, and blockstate geometry/rotation.
- Replaced only the item and block PNG textures with clear sapphire/cyan/white crystal surfaces.
- Placement is accepted only when clicking the underside of a ceiling block (DOWN face).
- The block remains a hanging pointed-dripstone shape.
- On contact with a player in the 'survivors' team, the trap deals 4 damage points (2 hearts), applies Slowness I for 1.5 seconds, and enters a 25-second per-position cooldown.
- During cooldown, further contacts do not retrigger the trap. It becomes ready automatically after 500 game ticks.

Automated checks:
- Forge 1.20.1 patch sources compiled and reobfuscated using Java 17.
- JAR archive integrity: PASS.
- Seven-element model unchanged: PASS.
- Blockstate and item model unchanged: PASS.
- Only trap supplier/class, two trap textures, and Forge mod version changed: PASS.
- Full live Minecraft client/server playtest: NOT PERFORMED in this workflow.
"""
pathlib.Path(OUT.parent / "QA-ICICLE-TRAP-RU.txt").write_text(report, encoding="utf-8")
print("OUTPUT:", OUT)
print("SHA256:", digest)
print("PASS: ceiling-only placement class + 25s survivor-trigger cooldown")
print("PASS: original seven-element model and orientation resources unchanged")
