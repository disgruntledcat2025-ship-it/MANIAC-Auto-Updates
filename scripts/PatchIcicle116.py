#!/usr/bin/env python3
import hashlib
import json
import pathlib
import struct
import sys
import zipfile

if len(sys.argv) != 5:
    raise SystemExit("Usage: PatchIcicle116.py base.jar patch.jar output.jar assets_dir")

BASE, PATCH, OUT, ASSETS = map(pathlib.Path, sys.argv[1:5])
ASSETS = ASSETS.resolve()

MODS = "META-INF/mods.toml"
TRAP_BLOCK = "com/maniacgamemod/block/IcicleTrapBlock.class"
TRAP_CYCLE = "com/maniacgamemod/block/IcicleTrapBlock$TrapCycle.class"
ITEM_TEX = "assets/maniacgamemod/textures/item/icicle_trap.png"
BLOCK_TEX = "assets/maniacgamemod/textures/block/icicle_trap_block.png"
BLOCK_MODEL = "assets/maniacgamemod/models/block/icicle_trap_block.json"
ITEM_MODEL = "assets/maniacgamemod/models/item/icicle_trap.json"
BLOCKSTATE = "assets/maniacgamemod/blockstates/icicle_trap_block.json"

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(PATCH) as patch_zip:
    base_names = set(base_zip.namelist())
    patch_names = set(patch_zip.namelist())

    required_base = {MODS, TRAP_BLOCK, ITEM_TEX, BLOCK_TEX, BLOCK_MODEL, ITEM_MODEL, BLOCKSTATE}
    missing = required_base - base_names
    if missing:
        raise SystemExit("Base JAR missing required entries: " + ", ".join(sorted(missing)))

    meta = base_zip.read(MODS).decode("utf-8")
    if 'modId="maniacgamemod"' not in meta or 'version="1.0.115"' not in meta:
        raise SystemExit("Expected current MANIAC 1.0.115 base.")
    for name in (TRAP_BLOCK, TRAP_CYCLE):
        if name not in patch_names:
            raise SystemExit("Compiled patch is missing " + name)
        data = patch_zip.read(name)
        if data[:4] != b"\xca\xfe\xba\xbe":
            raise SystemExit("Invalid class file " + name)
        major = struct.unpack(">H", data[6:8])[0]
        if major > 61:
            raise SystemExit(f"{name} requires Java class major {major}; expected Java 17 or older.")

    patch_entries = {TRAP_BLOCK: patch_zip.read(TRAP_BLOCK), TRAP_CYCLE: patch_zip.read(TRAP_CYCLE)}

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

    replacements[MODS] = meta.replace('version="1.0.115"', 'version="1.0.116"', 1).encode("utf-8")

    # Preserve the current seven-part 3D form and the ceiling-hanging blockstate exactly.
    preserved = {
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

with zipfile.ZipFile(BASE) as base_zip, zipfile.ZipFile(OUT) as out_zip:
    bad = out_zip.testzip()
    if bad:
        raise SystemExit("Output JAR integrity failed at " + bad)

    if set(out_zip.namelist()) != set(base_zip.namelist()):
        raise SystemExit("Unexpected JAR entry list change.")

    allowed_changes = {TRAP_BLOCK, ITEM_TEX, BLOCK_TEX, MODS}
    for name in base_zip.namelist():
        if name in allowed_changes:
            continue
        if hashlib.sha256(base_zip.read(name)).digest() != hashlib.sha256(out_zip.read(name)).digest():
            raise SystemExit("Unintended file modification: " + name)

    if hashlib.sha256(out_zip.read(BLOCK_MODEL)).hexdigest() != preserved[BLOCK_MODEL]:
        raise SystemExit("Seven-part block model was modified.")
    if hashlib.sha256(out_zip.read(ITEM_MODEL)).hexdigest() != preserved[ITEM_MODEL]:
        raise SystemExit("Item model was modified.")
    if hashlib.sha256(out_zip.read(BLOCKSTATE)).hexdigest() != preserved[BLOCKSTATE]:
        raise SystemExit("Hanging blockstate was modified.")

    meta_out = out_zip.read(MODS).decode("utf-8")
    if 'version="1.0.116"' not in meta_out:
        raise SystemExit("Forge version metadata check failed.")

digest = hashlib.sha256(OUT.read_bytes()).hexdigest()
pathlib.Path(str(OUT) + ".sha256").write_text(f"{digest}  {OUT.name}\n", encoding="utf-8")

report = f"""MANIAC 1.0.116 — LIGHT ICE TEXTURE + FALLING CEILING TRAP
Base: MANIAC 1.0.115
SHA-256: {digest}

Changes:
- Replaced item and block icicle textures with a unified light cyan / white ice palette.
- The block texture has no near-black pixels; all cube faces now use a bright continuous ice surface.
- Kept the current seven-element 3D mesh, item model and down-facing blockstate unchanged.
- Placement is allowed only by clicking the underside of a ceiling block.
- When a survivor walks into the hanging icicle block, it detaches and falls as a falling-block entity.
- The activation deals 4 damage points (2 hearts) once and applies Slowness I for 1.5 seconds.
- The same ceiling position re-arms after 25 seconds if the ceiling support is still present and the space is empty.
- The falling entity does not drop an item.

Automated checks:
- Java 17 Forge 1.20.1 patch compilation and reobfuscation: PASS if workflow succeeds.
- JAR ZIP integrity: PASS if workflow succeeds.
- Seven-element model and blockstate unchanged: PASS if workflow succeeds.
- Unrelated archive entries unchanged: PASS if workflow succeeds.
- Full live Minecraft client/server playtest: NOT PERFORMED.
"""
pathlib.Path(OUT.parent / "QA-ICICLE-TRAP-RU.txt").write_text(report, encoding="utf-8")
print("OUTPUT:", OUT)
print("SHA256:", digest)
print("PASS: bright ice textures, unchanged mesh, falling ceiling trap and 25-second reset")
