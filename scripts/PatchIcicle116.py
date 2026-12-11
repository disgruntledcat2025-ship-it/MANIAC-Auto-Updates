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

    metadata = base_zip.read(MODS).decode("utf-8")
    if 'modId="maniacgamemod"' not in metadata or 'version="1.0.115"' not in metadata:
        raise SystemExit("Expected MANIAC 1.0.115 base.")

    if TRAP_BLOCK not in patch_names:
        raise SystemExit("Compiled patch is missing " + TRAP_BLOCK)
    class_bytes = patch_zip.read(TRAP_BLOCK)
    if class_bytes[:4] != b"\xca\xfe\xba\xbe":
        raise SystemExit("Invalid compiled class file.")
    major = struct.unpack(">H", class_bytes[6:8])[0]
    if major > 61:
        raise SystemExit(f"Class requires Java class major {major}; expected Java 17 or older.")

    def read_png(path, expected):
        data = path.read_bytes()
        if data[:8] != b"\x89PNG\r\n\x1a\n":
            raise SystemExit(f"Invalid PNG signature: {path}")
        dimensions = struct.unpack(">II", data[16:24])
        if dimensions != expected:
            raise SystemExit(f"{path}: expected {expected}, got {dimensions}")
        return data

    replacements = {
        TRAP_BLOCK: class_bytes,
        ITEM_TEX: read_png(ASSETS / "icicle_trap_item.png", (32, 32)),
        BLOCK_TEX: read_png(ASSETS / "icicle_trap_block.png", (16, 16)),
    }

    metadata = metadata.replace('version="1.0.115"', 'version="1.0.116"', 1)
    replacements[MODS] = metadata.encode("utf-8")

    # Remove only the aggressive vanilla shading. Keep all cuboids, coordinates,
    # rotations, UVs and the blockstate exactly as authored.
    block_model = json.loads(base_zip.read(BLOCK_MODEL))
    if len(block_model.get("elements", [])) != 7:
        raise SystemExit("Expected seven existing icicle mesh elements.")
    for element in block_model["elements"]:
        element["shade"] = False
    block_model["ambientocclusion"] = False
    replacements[BLOCK_MODEL] = (json.dumps(block_model, ensure_ascii=False, indent=2) + "\n").encode("utf-8")

    original_geometry = []
    for element in block_model["elements"]:
        clean = dict(element)
        clean.pop("shade", None)
        original_geometry.append(clean)

    original_item_model = base_zip.read(ITEM_MODEL)
    original_blockstate = base_zip.read(BLOCKSTATE)

    # The patch replaces the existing class and four resources only; it does
    # not add extra classes or silently rewrite unrelated JAR entries.
    if set(replacements) - base_names:
        raise SystemExit("Patch attempts to add an unexpected JAR entry.")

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
        raise SystemExit("Output JAR integrity failed at " + bad)

    if set(out_zip.namelist()) != set(base_zip.namelist()):
        raise SystemExit("Unexpected JAR entry list change.")

    allowed_changes = {TRAP_BLOCK, ITEM_TEX, BLOCK_TEX, BLOCK_MODEL, MODS}
    for name in base_zip.namelist():
        if name in allowed_changes:
            continue
        if hashlib.sha256(base_zip.read(name)).digest() != hashlib.sha256(out_zip.read(name)).digest():
            raise SystemExit("Unintended file modification: " + name)

    # Check model geometry independently of lighting flags.
    base_model = json.loads(base_zip.read(BLOCK_MODEL))
    out_model = json.loads(out_zip.read(BLOCK_MODEL))
    if len(base_model.get("elements", [])) != 7 or len(out_model.get("elements", [])) != 7:
        raise SystemExit("Icicle geometry element count changed.")
    for base_element, out_element in zip(base_model["elements"], out_model["elements"]):
        base_geometry = dict(base_element)
        out_geometry = dict(out_element)
        base_geometry.pop("shade", None)
        out_geometry.pop("shade", None)
        if base_geometry != out_geometry:
            raise SystemExit("Icicle geometry, UV, or rotation was modified.")

    if base_zip.read(ITEM_MODEL) != out_zip.read(ITEM_MODEL):
        raise SystemExit("Icicle item model was modified.")
    if original_blockstate != out_zip.read(BLOCKSTATE):
        raise SystemExit("Icicle blockstate was modified.")

    out_meta = out_zip.read(MODS).decode("utf-8")
    if 'version="1.0.116"' not in out_meta:
        raise SystemExit("Forge version metadata check failed.")

digest = hashlib.sha256(OUT.read_bytes()).hexdigest()
pathlib.Path(str(OUT) + ".sha256").write_text(f"{digest}  {OUT.name}\n", encoding="utf-8")

report = f"""MANIAC 1.0.116 — LIGHT ICE + FALLING CEILING ICICLE
Base: MANIAC 1.0.115
SHA-256: {digest}

Changes:
- Replaced item and block textures with a unified pale cyan / ice-white crystal palette.
- Removed near-black material colours from the block texture.
- Disabled model ambient occlusion and per-element shade only; preserved all seven cuboids, UVs, positions, rotations, item model and blockstate.
- Placement is accepted only by clicking the underside of a ceiling block.
- When a survivor passes into the hanging icicle's space, it detaches and falls as a FallingBlockEntity.
- The falling crystal is configured to hurt entities on impact; damage is filtered to survivors and set to 4 damage points (2 hearts), with Slowness I for 1.5 seconds.
- The original ceiling position re-arms after 25 seconds if the support remains and the space is clear.
- The falling entity is configured not to drop an item.
- All unrelated MANIAC 1.0.115 archive entries remain byte-identical.

Automated checks:
- Forge 1.20.1 Java 17 compile and reobfuscation: PASS if workflow succeeds.
- JAR archive integrity and exact entry list: PASS if workflow succeeds.
- Seven-element geometry, UVs and rotations unchanged: PASS if workflow succeeds.
- Item model and blockstate unchanged: PASS if workflow succeeds.
- All unrelated archive entries byte-identical: PASS if workflow succeeds.
- Full live Minecraft client/server playtest: NOT PERFORMED.
"""
pathlib.Path(OUT.parent / "QA-ICICLE-TRAP-RU.txt").write_text(report, encoding="utf-8")
print("OUTPUT:", OUT)
print("SHA256:", digest)
print("PASS: no extra class entries; model geometry preserved; only allowed resources changed")
