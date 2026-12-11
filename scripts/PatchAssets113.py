#!/usr/bin/env python3
import json, pathlib, struct, sys, zipfile

if len(sys.argv) != 4:
    raise SystemExit("Usage: PatchAssets113.py input.jar output.jar assets_dir")
BASE, OUT, ASSETS = map(pathlib.Path, sys.argv[1:4])
ASSETS = ASSETS.resolve()
MODS = "META-INF/mods.toml"
ITEM_MODEL = "assets/maniacgamemod/models/item/icicle_trap.json"
BLOCK_MODEL = "assets/maniacgamemod/models/block/icicle_trap_block.json"
ITEM_TEX = "assets/maniacgamemod/textures/item/icicle_trap.png"
BLOCK_TEX = "assets/maniacgamemod/textures/block/icicle_trap_block.png"
SWORD_MODEL = "assets/maniacgamemod/models/item/yeti_sword.json"

with zipfile.ZipFile(BASE) as zin:
    names = set(zin.namelist())
    if MODS not in names:
        raise SystemExit("Missing Forge metadata")
    meta = zin.read(MODS).decode("utf-8")
    if 'version="1.0.112"' not in meta:
        raise SystemExit("Expected MANIAC 1.0.112 base")
    replacements = {
        MODS: meta.replace('version="1.0.112"', 'version="1.0.113"', 1).encode("utf-8"),
        ITEM_MODEL: (ASSETS / "icicle_trap_item_model.json").read_bytes(),
        BLOCK_MODEL: (ASSETS / "icicle_trap_block_model.json").read_bytes(),
        ITEM_TEX: (ASSETS / "icicle_trap_113.png").read_bytes(),
        BLOCK_TEX: (ASSETS / "icicle_trap_block_113.png").read_bytes(),
    }

    # Keep the twenty-part mesh, but make its transforms explicit and remove inherited
    # parent transforms that may be handled differently by client model loaders.
    sword = json.loads(zin.read(SWORD_MODEL))
    if len(sword.get("elements", [])) != 20:
        raise SystemExit("Yeti sword mesh should contain 20 elements")
    sword.pop("parent", None)
    sword["gui_light"] = "front"
    sword.setdefault("textures", {})["layer0"] = "maniacgamemod:item/yeti_blade"
    sword.setdefault("textures", {})["particle"] = "maniacgamemod:item/yeti_blade"
    display = sword.setdefault("display", {})
    display["thirdperson_righthand"] = {"rotation":[0,-90,55],"translation":[0,2,0],"scale":[0.95,0.95,0.95]}
    display["thirdperson_lefthand"] = {"rotation":[0,90,-55],"translation":[0,2,0],"scale":[0.95,0.95,0.95]}
    display["firstperson_righthand"] = {"rotation":[0,-90,25],"translation":[0,0,0],"scale":[0.95,0.95,0.95]}
    display["firstperson_lefthand"] = {"rotation":[0,90,-25],"translation":[0,0,0],"scale":[0.95,0.95,0.95]}
    display["gui"] = {"rotation":[15,45,0],"translation":[0,0,0],"scale":[1.22,1.22,1.22]}
    display["ground"] = {"rotation":[0,0,0],"translation":[0,2,0],"scale":[0.7,0.7,0.7]}
    display["fixed"] = {"rotation":[0,180,0],"translation":[0,0,0],"scale":[0.85,0.85,0.85]}
    replacements[SWORD_MODEL] = (json.dumps(sword, ensure_ascii=False, indent=2) + "\n").encode("utf-8")

    # Validate PNG dimensions without adding build dependencies.
    expected = {ITEM_TEX:(32,32), BLOCK_TEX:(16,16)}
    for path, dims in expected.items():
        data = replacements[path]
        if data[:8] != bytes([137, 80, 78, 71, 13, 10, 26, 10]):
            raise SystemExit(f"{path}: invalid PNG signature")
        actual = struct.unpack(">II", data[16:24])
        if actual != dims:
            raise SystemExit(f"{path}: expected {dims}, got {actual}")
    block = json.loads(replacements[BLOCK_MODEL])
    item = json.loads(replacements[ITEM_MODEL])
    if len(block.get("elements", [])) != 7:
        raise SystemExit("Icicle block should have seven geometry elements")
    if item.get("textures", {}).get("layer0") != "maniacgamemod:item/icicle_trap":
        raise SystemExit("Icicle item texture binding failed")

    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w") as zout:
        zout.comment = zin.comment
        for info in zin.infolist():
            data = replacements.get(info.filename)
            if data is None:
                data = zin.read(info.filename)
            zout.writestr(info, data)

with zipfile.ZipFile(OUT) as check:
    bad = check.testzip()
    if bad:
        raise SystemExit("ZIP integrity failed at " + bad)
    meta = check.read(MODS).decode("utf-8")
    if 'version="1.0.113"' not in meta:
        raise SystemExit("Output version invalid")
    sword = json.loads(check.read(SWORD_MODEL))
    if len(sword.get("elements", [])) != 20 or "parent" in sword:
        raise SystemExit("Standalone Yeti model validation failed")
    for path in (ITEM_MODEL, BLOCK_MODEL, ITEM_TEX, BLOCK_TEX):
        if path not in check.namelist():
            raise SystemExit("Missing resource " + path)
print("PASS: MANIAC version 1.0.113")
print("PASS: crystalline icicle item texture (32x32) and seven-element trap model")
print("PASS: standalone Yeti sword model with 20 elements and explicit transforms")
print("PASS: PNG dimensions, resource paths, and ZIP integrity")
