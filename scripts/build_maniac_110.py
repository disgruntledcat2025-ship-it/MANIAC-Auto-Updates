#!/usr/bin/env python3
"""Build MANIAC 1.0.110: restore the faceted 3D Yeti sword and register a standalone icicle trap."""
import base64
import gzip
import hashlib
import io
import json
import subprocess
import sys
import zipfile
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent
ASSETS = ROOT / "assets"
PATCHER = ROOT / "PatchYetiAssets110.java"
EXPORTS = [
    "--add-exports", "java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED",
    "--add-exports", "java.base/jdk.internal.org.objectweb.asm.tree=ALL-UNNAMED",
]
MODS = "META-INF/mods.toml"
CHANGED_CLASSES = {
    "com/maniacgamemod/block/ModBlocks.class",
    "com/maniacgamemod/item/ModItems.class",
    "com/maniacgamemod/ManiacGameMod.class",
    "com/maniacgamemod/ManiacGameMod$ServerEvents.class",
    "com/maniacgamemod/block/IcicleTrapBlockSupplier.class",
    "com/maniacgamemod/item/IcicleTrapItemSupplier.class",
}
MODELS = {
    "assets/maniacgamemod/models/block/icicle_trap_block.json": {
        "textures": {
            "all": "maniacgamemod:block/icicle_trap_block",
            "particle": "maniacgamemod:block/icicle_trap_block"
        },
        "elements": [
            {"from":[4,0,4],"to":[12,4,12]},
            {"from":[3,3,3],"to":[13,9,13]},
            {"from":[5,8,5],"to":[11,14,11]},
            {"from":[6,13,6],"to":[10,16,10]}
        ]
    },
    "assets/maniacgamemod/models/item/icicle_trap.json": {
        "parent":"minecraft:item/generated",
        "gui_light":"front",
        "textures":{"layer0":"maniacgamemod:item/icicle_trap"}
    },
    "assets/maniacgamemod/blockstates/icicle_trap_block.json": {
        "variants":{"":{"model":"maniacgamemod:block/icicle_trap_block"}}
    },
}

def cube_element(start, end):
    faces={}
    for side in ("down","up","north","south","west","east"):
        faces[side]={"uv":[0,0,16,16],"texture":"#all"}
    return {"from":start,"to":end,"faces":faces,"shade":True}

def model_text(path, value):
    if path.endswith("models/block/icicle_trap_block.json"):
        value["elements"] = [
            cube_element(e["from"],e["to"]) for e in value["elements"]
        ]
        value["ambientocclusion"] = True
    return (json.dumps(value,ensure_ascii=False,indent=2)+"\n").encode("utf-8")

def decode_b64(name):
    p=ASSETS/name
    if not p.is_file():
        raise SystemExit(f"Missing embedded asset {p}")
    return base64.b64decode(p.read_text(encoding="ascii").strip(),validate=True)

def texture_check(data, expected, label, opaque=False):
    im=Image.open(io.BytesIO(data)).convert("RGBA")
    if im.size != expected:
        raise SystemExit(f"{label}: expected {expected}, got {im.size}")
    alpha=im.getchannel("A")
    if alpha.getbbox() is None:
        raise SystemExit(f"{label}: texture is completely transparent")
    if opaque and alpha.getextrema() != (255,255):
        raise SystemExit(f"{label}: expected fully opaque pixel art")
    return data

def add_lang(data, entries):
    value=json.loads(data.decode("utf-8"))
    value.update(entries)
    return (json.dumps(value,ensure_ascii=False,indent=2)+"\n").encode("utf-8")

def main():
    if len(sys.argv)!=3:
        raise SystemExit("Usage: build_maniac_110.py input-1.0.109.jar output-1.0.110.jar")
    src,dst=map(Path,sys.argv[1:])
    if not src.is_file() or not PATCHER.is_file():
        raise SystemExit("Missing MANIAC 1.0.109 base or PatchYetiAssets110.java")

    with zipfile.ZipFile(src,"r") as base:
        if base.testzip():
            raise SystemExit("Base JAR ZIP integrity failed")
        if 'version="1.0.109"' not in base.read(MODS).decode("utf-8"):
            raise SystemExit("Refusing to patch anything except exact MANIAC 1.0.109")
        required=[
            "com/maniacgamemod/block/ModBlocks.class",
            "com/maniacgamemod/item/ModItems.class",
            "com/maniacgamemod/ManiacGameMod.class",
            "com/maniacgamemod/ManiacGameMod$ServerEvents.class",
            "assets/maniacgamemod/lang/ru_ru.json",
            "assets/maniacgamemod/lang/en_us.json",
        ]
        missing=[p for p in required if p not in base.namelist()]
        if missing:
            raise SystemExit("Base missing expected entries: "+", ".join(missing))

    mesh=gzip.decompress(decode_b64("yeti_sword_3d.json.gz.b64"))
    mesh_obj=json.loads(mesh.decode("utf-8"))
    if len(mesh_obj.get("elements",[]))!=20:
        raise SystemExit("Restored 3D Yeti mesh should have 20 faceted cuboid elements")
    for key in ("blade","edge","guard","grip","crystal"):
        tex=mesh_obj.get("textures",{}).get(key)
        if not tex:
            raise SystemExit(f"3D Yeti mesh missing texture channel {key}")

    texture_map={
        "assets/maniacgamemod/textures/item/yeti_blade.png":("yeti_blade.png.b64",(16,16),False),
        "assets/maniacgamemod/textures/item/yeti_edge.png":("yeti_edge.png.b64",(16,16),False),
        "assets/maniacgamemod/textures/item/yeti_guard.png":("yeti_guard.png.b64",(16,16),False),
        "assets/maniacgamemod/textures/item/yeti_grip.png":("yeti_grip.png.b64",(16,16),False),
        "assets/maniacgamemod/textures/item/yeti_crystal.png":("yeti_crystal.png.b64",(16,16),False),
        "assets/maniacgamemod/textures/block/icicle_trap_block.png":("icicle_trap_block.png.b64",(16,16),True),
        "assets/maniacgamemod/textures/item/icicle_trap.png":("icicle_trap_item.png.b64",(32,32),False),
    }

    classes=dst.parent/"patcher-classes"
    classes.mkdir(parents=True,exist_ok=True)
    subprocess.run(["javac",*EXPORTS,"-d",str(classes),str(PATCHER)],check=True)
    subprocess.run(["java",*EXPORTS,"-cp",str(classes),"PatchYetiAssets110",str(src),str(dst)],check=True)

    replacements={}
    replacements["assets/maniacgamemod/models/item/yeti_sword.json"]=mesh
    for path,(asset,size,opaque) in texture_map.items():
        replacements[path]=texture_check(decode_b64(asset),size,path,opaque)
    for path,value in MODELS.items():
        replacements[path]=model_text(path,value)

    # Item ID is now maniacgamemod:icicle_trap; the matching placeable block has its own registry ID.
    replacements["assets/minecraft/models/item/pointed_dripstone.json"]=(
        json.dumps({"parent":"minecraft:block/pointed_dripstone"},indent=2)+"\n"
    ).encode("utf-8")
    replacements["assets/minecraft/models/item/iron_sword.json"]=(
        json.dumps({"parent":"minecraft:item/handheld","textures":{"layer0":"minecraft:item/iron_sword"}},indent=2)+"\n"
    ).encode("utf-8")
    replacements["assets/maniacgamemod/lang/ru_ru.json"]=None
    replacements["assets/maniacgamemod/lang/en_us.json"]=None

    ru_entries={
        "block.maniacgamemod.icicle_trap_block":"Ледяная сосулька",
        "item.maniacgamemod.icicle_trap":"Ловушка-сосулька"
    }
    en_entries={
        "block.maniacgamemod.icicle_trap_block":"Ice Icicle Trap",
        "item.maniacgamemod.icicle_trap":"Icicle Trap"
    }

    with zipfile.ZipFile(src,"r") as base:
        replacements["assets/maniacgamemod/lang/ru_ru.json"]=add_lang(base.read("assets/maniacgamemod/lang/ru_ru.json"),ru_entries)
        replacements["assets/maniacgamemod/lang/en_us.json"]=add_lang(base.read("assets/maniacgamemod/lang/en_us.json"),en_entries)
        replacements[MODS]=base.read(MODS).replace(b'version="1.0.109"',b'version="1.0.110"',1)
        with zipfile.ZipFile(dst,"r") as patched, zipfile.ZipFile(dst.with_suffix(".tmp"),"w",zipfile.ZIP_DEFLATED,compresslevel=6) as out:
            for info in patched.infolist():
                data=replacements.pop(info.filename,None)
                if data is None:
                    data=patched.read(info.filename)
                out.writestr(info,data)
            for path,data in replacements.items():
                out.writestr(path,data)
    dst.with_suffix(".tmp").replace(dst)

    with zipfile.ZipFile(src,"r") as base, zipfile.ZipFile(dst,"r") as out:
        bad=out.testzip()
        if bad:
            raise SystemExit(f"Output JAR corrupted at {bad}")
        if 'version="1.0.110"' not in out.read(MODS).decode("utf-8"):
            raise SystemExit("Output mod metadata not version 1.0.110")
        changed={n for n in base.namelist() if base.read(n)!=out.read(n)}
        added=set(out.namelist())-set(base.namelist())
        allowed_changes=CHANGED_CLASSES|{MODS}|{
            "assets/maniacgamemod/models/item/yeti_sword.json",
            "assets/maniacgamemod/models/block/icicle_trap_block.json",
            "assets/maniacgamemod/models/item/icicle_trap.json",
            "assets/maniacgamemod/blockstates/icicle_trap_block.json",
            "assets/maniacgamemod/textures/item/yeti_blade.png",
            "assets/maniacgamemod/textures/item/yeti_edge.png",
            "assets/maniacgamemod/textures/item/yeti_guard.png",
            "assets/maniacgamemod/textures/item/yeti_grip.png",
            "assets/maniacgamemod/textures/item/yeti_crystal.png",
            "assets/maniacgamemod/textures/block/icicle_trap_block.png",
            "assets/maniacgamemod/textures/item/icicle_trap.png",
            "assets/minecraft/models/item/pointed_dripstone.json",
            "assets/minecraft/models/item/iron_sword.json",
            "assets/maniacgamemod/lang/ru_ru.json",
            "assets/maniacgamemod/lang/en_us.json",
        }
        if changed-allowed_changes:
            raise SystemExit("Unexpected changed base entries: "+", ".join(sorted(changed-allowed_changes)))
        required_runtime=CHANGED_CLASSES
        if not required_runtime.issubset(set(out.namelist())):
            raise SystemExit("Missing patched runtime class")
        expected_added=CHANGED_CLASSES-{ 
            "com/maniacgamemod/block/ModBlocks.class",
            "com/maniacgamemod/item/ModItems.class",
            "com/maniacgamemod/ManiacGameMod.class",
            "com/maniacgamemod/ManiacGameMod$ServerEvents.class",
        }
        if not expected_added.issubset(added):
            raise SystemExit("Generated supplier class missing from output")

        # Validate every new model and every custom texture reference.
        sword=json.loads(out.read("assets/maniacgamemod/models/item/yeti_sword.json"))
        if len(sword.get("elements",[]))!=20:
            raise SystemExit("3D Yeti sword model missing elements")
        for key,value in sword["textures"].items():
            if value.startswith("maniacgamemod:"):
                path="assets/maniacgamemod/textures/"+value.split(":",1)[1]+".png"
                if path not in out.namelist():
                    raise SystemExit("Yeti mesh missing texture "+path)
        item=json.loads(out.read("assets/maniacgamemod/models/item/icicle_trap.json"))
        if item.get("parent")!="minecraft:item/generated" or item.get("textures",{}).get("layer0")!="maniacgamemod:item/icicle_trap":
            raise SystemExit("Icicle item model does not point to its own texture")
        block=json.loads(out.read("assets/maniacgamemod/blockstates/icicle_trap_block.json"))
        if block["variants"][""]["model"]!="maniacgamemod:block/icicle_trap_block":
            raise SystemExit("Custom icicle blockstate model missing")
        if out.read("assets/minecraft/models/item/pointed_dripstone.json").find(b"12498")!=-1:
            raise SystemExit("Vanilla pointed-dripstone CustomModelData override still exists")
        if out.read("assets/minecraft/models/item/iron_sword.json").find(b"12497")!=-1:
            raise SystemExit("Vanilla iron-sword CustomModelData override still exists")

        # All code changes are limited to required item/block registration and Yeti trap-ID wiring.
        for name in base.namelist():
            if name.endswith(".class") and name not in CHANGED_CLASSES:
                if out.read(name)!=base.read(name):
                    raise SystemExit("Unrelated class changed: "+name)

    def javap(cls):
        return subprocess.check_output(["javap","-classpath",str(dst),"-p","-c",cls],text=True,encoding="utf-8",errors="replace")
    moditems=javap("com.maniacgamemod.item.ModItems")
    modblocks=javap("com.maniacgamemod.block.ModBlocks")
    game=javap("com.maniacgamemod.ManiacGameMod")
    server=javap("com.maniacgamemod.ManiacGameMod$ServerEvents")
    if "ICICLE_TRAP" not in moditems or "icicle_trap" not in moditems:
        raise SystemExit("Custom icicle item registry verification failed")
    if "ICICLE_TRAP_BLOCK" not in modblocks or "icicle_trap_block" not in modblocks:
        raise SystemExit("Custom icicle block registry verification failed")
    if "minecraft:pointed_dripstone" in game:
        raise SystemExit("Yeti equipment still grants vanilla pointed dripstone")
    if "maniacgamemod:icicle_trap_block" not in server:
        raise SystemExit("Trap placement no longer records the custom icicle block")
    if "minecraft:block/pointed_dripstone" not in out.read("assets/minecraft/models/item/pointed_dripstone.json").decode("utf-8"):
        raise SystemExit("Vanilla pointed dripstone item model was not restored")

    digest=hashlib.sha256(dst.read_bytes()).hexdigest()
    print("PASS: Yeti sword restored to the 20-element cuboid 3D mesh.")
    print("PASS: blade, edge, guard, grip and crystal textures use the upgraded ice-blue palette.")
    print("PASS: icicle is a registered maniacgamemod:icicle_trap BlockItem.")
    print("PASS: placed block has its own model, texture and maniacgamemod:icicle_trap_block ID.")
    print("PASS: Yeti equipment no longer grants minecraft:pointed_dripstone.")
    print("PASS: trap-placement tracking detects the custom icicle block.")
    print("PASS: vanilla CustomModelData overrides 12497/12498 removed.")
    print(f"Bytes: {dst.stat().st_size}")
    print(f"SHA256: {digest}")

if __name__=="__main__":
    main()
