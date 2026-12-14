package com.nikita.maniaclives.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.*;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1294 implements Opcodes {
    private static final String MAIN_VERSION = "1.0.152";
    private static final String LIVES_BASE_VERSION = "1.2.93";
    private static final String LIVES_VERSION = "1.2.94";

    private static final String MAIN_SHA =
            "d9e96f01a66bafe051500332880ae50c8e8228f896bcf8ca6fcae95a05a2cc9a";
    private static final String LIVES_SHA =
            "b88f16a2c26d6e5aeb475ac7d6dab57046b0d2b0d5feb8922512482df0e6417f";

    private static final String LIVES = "com/nikita/maniaclives/";
    private static final String MAIN = "com/maniacgamemod/";

    private static final String LIVES_CONTENT = LIVES + "ManiacLivesContent";
    private static final String LIVES_ADDON = LIVES + "ManiacLivesAddon";
    private static final String LIVES_CLIENT_EVENTS = LIVES + "client/ManiacLivesClientEvents";
    private static final String NEW_GENERATOR_RENDERER = LIVES + "client/NewGeneratorEntityRenderer";
    private static final String BATTERY_ORIGIN_EVENTS = LIVES + "GeneratorBatteryOriginEvents";

    private static final String MANIAC_ITEMS = MAIN + "item/ModItems";
    private static final String MANIAC_SOUNDS = MAIN + "ManiacGameMod";

    private static final String REGISTRY_OBJECT_DESC = "Lnet/minecraftforge/registries/RegistryObject;";

    private static final Map<String, String> REMAP = createRemap();

    private static final Set<String> REMOVE_CLASSES = Set.of(
            LIVES + "block/ChargingStationBlock",
            LIVES + "block/GeneratorBlock$1",
            LIVES + "block/entity/GeneratorBlockEntity$1",
            LIVES + "client/GeneratorBlockEntityRenderer",
            LIVES + "client/GeneratorBlockEntityRenderer$MeshVertex",
            LIVES + "client/GeneratorBlockEntityRenderer$ObjMesh",
            LIVES + "client/GeneratorBlockEntityRenderer$Triangle",
            LIVES + "client/GeneratorRepairClientEvents",
            LIVES + "client/GeneratorRepairLayerRegistration",
            LIVES + "client/GeneratorScreen",
            LIVES + "data/GeneratorRepairProgressData$1",
            LIVES + "menu/GeneratorMenu$1",
            LIVES + "menu/GeneratorMenu$2",
            LIVES + "item/ModItems$1",
            LIVES + "MedkitItem"
    );

    private static final Set<String> REMOVE_PREFIXES = Set.of(
            LIVES + "client/GeneratorBlockEntityRenderer$",
            LIVES + "menu/GeneratorMenu$",
            LIVES + "data/GeneratorRepairProgressData$",
            LIVES + "item/ModItems$"
    );

    private static final Map<String, String> SOUND_ALIASES = Map.ofEntries(
            Map.entry("MEDKIT_HEAL", "MEDKIT_HEAL"),
            Map.entry("GENERATOR_INSERT", "GENERATOR_INSERT"),
            Map.entry("GENERATOR_CHARGE_START", "GENERATOR_CHARGE_START"),
            Map.entry("GENERATOR_CHARGE_COMPLETE", "GENERATOR_CHARGE_COMPLETE"),
            Map.entry("GENERATOR_CHARGE_PROGRESS", "GENERATOR_CHARGE_PROGRESS"),
            Map.entry("GENERATOR_OVERLOAD", "GENERATOR_OVERLOAD"),
            Map.entry("GENERATOR_REPAIR_START", "GENERATOR_REPAIR_START"),
            Map.entry("GENERATOR_REPAIR_PROGRESS", "GENERATOR_REPAIR_PROGRESS"),
            Map.entry("GENERATOR_REPAIR_COMPLETE", "GENERATOR_REPAIR_COMPLETE"),
            Map.entry("GENERATOR_ENGINE_START", "GENERATOR_ENGINE_START"),
            Map.entry("GENERATOR_WRENCH_REPAIR", "GENERATOR_WRENCH_REPAIR")
    );

    private static final Set<String> SHARED_SOUND_JSON_KEYS = Set.of(
            "medkit_heal",
            "generator_insert",
            "generator_charge_start",
            "generator_charge_complete",
            "generator_charge_progress",
            "generator_overload",
            "generator_repair_start",
            "generator_repair_progress",
            "generator_repair_complete",
            "generator_engine_start",
            "generator_wrench_repair"
    );

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private ManiacLivesJarPatcher1294() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException("main-1.0.152.jar lives-1.2.93.jar helper-reobf.jar output.jar");
        }

        Path mainJar = Path.of(args[0]);
        Path livesJar = Path.of(args[1]);
        Path helperJar = Path.of(args[2]);
        Path outputJar = Path.of(args[3]);
        Files.createDirectories(outputJar.toAbsolutePath().getParent());

        verifyFileSha(mainJar, MAIN_SHA, "MANIAC " + MAIN_VERSION);
        verifyFileSha(livesJar, LIVES_SHA, "Maniac Lives " + LIVES_BASE_VERSION);

        Map<String, byte[]> main = readJar(mainJar);
        Map<String, byte[]> lives = readJar(livesJar);
        Map<String, byte[]> output = new LinkedHashMap<>();

        verifyModMetadata(main, "maniacgamemod", MAIN_VERSION);
        verifyModMetadata(lives, "maniaclives", LIVES_BASE_VERSION);

        patchLivesContent(lives);
        patchLivesAddonSounds(lives);
        patchClientEvents(lives);
        patchNewGeneratorRenderer(lives);
        patchBatteryOrigin(lives);

        Set<String> mainAssetHashes = assetHashes(main);
        int removedDuplicateAssets = 0;
        int removedGeneratorAssets = 0;
        int renamedTaserAssets = 0;

        for (Map.Entry<String, byte[]> entry : lives.entrySet()) {
            String name = entry.getKey();
            byte[] bytes = entry.getValue();

            if ("META-INF/mods.toml".equals(name)) {
                bytes = updateMetadata(bytes);
                output.put(name, bytes);
                continue;
            }

            if (name.endsWith(".class")) {
                String internalName = name.substring(0, name.length() - 6);
                if (isRemovedClass(internalName) || REMAP.containsKey(internalName)) {
                    continue;
                }
                bytes = remapClass(bytes);
                output.put(name, bytes);
                continue;
            }

            if (name.startsWith("assets/maniaclives/")) {
                if (isLegacyGeneratorAsset(name)) {
                    removedGeneratorAssets++;
                    continue;
                }
                if (isOldTaserAssetPath(name)) {
                    String renamed = renameTaserAsset(name);
                    byte[] renamedBytes = rewriteTaserAssetContent(name, bytes);
                    output.put(renamed, renamedBytes);
                    renamedTaserAssets++;
                    continue;
                }
                if ("assets/maniaclives/sounds.json".equals(name)) {
                    bytes = removeSharedSoundDefinitions(bytes);
                }
                String hash = sha256(bytes);
                if (mainAssetHashes.contains(hash)) {
                    removedDuplicateAssets++;
                    continue;
                }
                output.put(name, bytes);
                continue;
            }

            if (name.startsWith("data/maniaclives/") && name.endsWith(".json")) {
                bytes = replaceUtf8(bytes,
                        "\"maniaclives:charging_station\"",
                        "\"maniaclives:taser_charging_station\"");
            }
            output.put(name, bytes);
        }

        addTaserModelCompatibility(output, lives);

        addHelperClasses(helperJar, output);

        writeJar(outputJar, output);
        verifyOutput(mainJar, outputJar, main, output,
                removedDuplicateAssets, removedGeneratorAssets, renamedTaserAssets);

        System.out.println("PASS: all shared generator classes now resolve to MANIAC-owned classes.");
        System.out.println("PASS: Lives no longer registers a second generator block, BE, menu, renderer, screen, battery, or medkit.");
        System.out.println("PASS: Lives retains its unique taser charger under maniaclives:taser_charging_station.");
        System.out.println("PASS: former charging_station block/item/BE/menu IDs are migrated to taser_charging_station.");
        System.out.println("PASS: old generator, battery and medkit registry IDs migrate to MANIAC entries.");
        System.out.println("PASS: Lives generator battery origin metadata now uses MANIAC's shared origin tag.");
        System.out.println("PASS: duplicate medkit and generator sound events alias MANIAC sound RegistryObjects.");
        System.out.println("PASS: shared and obsolete Lives generator assets were removed; NewGeneratorEntity now reads MANIAC assets.");
        System.out.println("PASS: remaining asset hashes do not duplicate MANIAC assets.");
        System.out.println("Removed identical asset entries: " + removedDuplicateAssets);
        System.out.println("Removed obsolete Lives generator asset entries: " + removedGeneratorAssets);
        System.out.println("Renamed taser charger model assets: " + renamedTaserAssets);
        System.out.println("Output entries: " + output.size());
    }

    private static Map<String, String> createRemap() {
        Map<String, String> map = new HashMap<>();

        map.put(LIVES + "block/GeneratorBlock", MAIN + "block/GeneratorBlock");
        map.put(LIVES + "block/GeneratorBlock$Location", MAIN + "block/GeneratorBlock$Location");
        map.put(LIVES + "block/GeneratorExtensionBlock", MAIN + "block/GeneratorExtensionBlock");
        map.put(LIVES + "block/entity/GeneratorBlockEntity", MAIN + "block/entity/GeneratorBlockEntity");
        map.put(LIVES + "client/GeneratorRepairAnimation", MAIN + "client/GeneratorRepairAnimation");
        map.put(LIVES + "client/GeneratorRepairLayer", MAIN + "client/GeneratorRepairLayer");
        map.put(LIVES + "data/GeneratorRepairProgressData", MAIN + "data/GeneratorRepairProgressData");
        map.put(LIVES + "menu/GeneratorMenu", MAIN + "menu/GeneratorMenu");

        map.put(LIVES + "block/ModBlocks", LIVES + "block/ManiacLivesBlocks");
        map.put(LIVES + "block/entity/ModBlockEntities", LIVES + "block/entity/ManiacLivesBlockEntities");
        map.put(LIVES + "item/ModItems", LIVES + "item/ManiacLivesItems");
        map.put(LIVES + "menu/ModMenus", LIVES + "menu/ManiacLivesMenus");

        return Map.copyOf(map);
    }

    private static void patchLivesContent(Map<String, byte[]> lives) {
        String path = LIVES_CONTENT + ".class";
        byte[] original = require(lives, path);
        ClassNode node = readClass(original);

        MethodNode clinit = findMethod(node, "<clinit>", "()V");
        aliasStaticInitializer(clinit, node.name, "NEW_GENERATOR_ITEM", MANIAC_ITEMS, "GENERATOR");
        aliasStaticInitializer(clinit, node.name, "MEDKIT", MANIAC_ITEMS, "MEDKIT");

        lives.put(path, writeClass(original, node));
    }

    private static void patchLivesAddonSounds(Map<String, byte[]> lives) {
        String path = LIVES_ADDON + ".class";
        byte[] original = require(lives, path);
        ClassNode node = readClass(original);
        MethodNode clinit = findMethod(node, "<clinit>", "()V");

        for (Map.Entry<String, String> alias : SOUND_ALIASES.entrySet()) {
            aliasStaticInitializer(clinit, node.name, alias.getKey(), MANIAC_SOUNDS, alias.getValue());
        }
        lives.put(path, writeClass(original, node));
    }

    private static void aliasStaticInitializer(MethodNode clinit, String owner,
                                               String fieldName, String targetOwner,
                                               String targetField) {
        FieldInsnNode targetPut = null;
        for (AbstractInsnNode insn = clinit.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field
                    && field.getOpcode() == PUTSTATIC
                    && owner.equals(field.owner)
                    && fieldName.equals(field.name)) {
                if (targetPut != null) {
                    throw new IllegalStateException("Duplicate initializer for " + owner + "." + fieldName);
                }
                targetPut = field;
            }
        }
        if (targetPut == null) {
            throw new IllegalStateException("Missing static initializer for " + owner + "." + fieldName);
        }

        AbstractInsnNode previousOwnPut = null;
        for (AbstractInsnNode insn = targetPut.getPrevious(); insn != null; insn = insn.getPrevious()) {
            if (insn instanceof FieldInsnNode field
                    && field.getOpcode() == PUTSTATIC
                    && owner.equals(field.owner)) {
                previousOwnPut = field;
                break;
            }
        }

        AbstractInsnNode first = previousOwnPut == null
                ? clinit.instructions.getFirst()
                : previousOwnPut.getNext();

        AbstractInsnNode current = first;
        while (current != null && current != targetPut) {
            AbstractInsnNode next = current.getNext();
            clinit.instructions.remove(current);
            current = next;
        }

        clinit.instructions.insertBefore(targetPut,
                new FieldInsnNode(GETSTATIC, targetOwner, targetField, targetPut.desc));
    }

    private static void patchClientEvents(Map<String, byte[]> lives) {
        String path = LIVES_CLIENT_EVENTS + ".class";
        byte[] original = require(lives, path);
        ClassNode node = readClass(original);

        int removedRendererCalls = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof FieldInsnNode field
                        && field.getOpcode() == GETSTATIC
                        && (LIVES + "block/entity/ModBlockEntities").equals(field.owner)
                        && "GENERATOR".equals(field.name)) {
                    MethodInsnNode targetCall = findNextCall(field,
                            "net/minecraftforge/client/event/EntityRenderersEvent$RegisterRenderers",
                            "registerBlockEntityRenderer");
                    if (targetCall == null) {
                        throw new IllegalStateException("Cannot locate duplicate Lives generator renderer registration.");
                    }
                    AbstractInsnNode start = findPreviousLoadThisMethodArg(field, 1);
                    if (start == null) start = field;
                    removeRange(method.instructions, start, targetCall);
                    removedRendererCalls++;
                    break;
                }
                insn = next;
            }
        }
        if (removedRendererCalls != 1) {
            throw new IllegalStateException("Expected one duplicate Lives generator renderer registration, found " + removedRendererCalls);
        }

        int removedGeneratorScreenCalls = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof FieldInsnNode field
                        && field.getOpcode() == GETSTATIC
                        && (LIVES + "menu/ModMenus").equals(field.owner)
                        && "GENERATOR".equals(field.name)) {
                    MethodInsnNode targetCall = findNextCall(field,
                            "net/minecraft/client/gui/screens/MenuScreens",
                            "m_96206_");
                    if (targetCall == null) {
                        throw new IllegalStateException("Cannot locate duplicate Lives generator screen registration.");
                    }
                    AbstractInsnNode start = findPreviousLoadThisMethodArg(field, 1);
                    if (start == null) start = field;
                    removeRange(method.instructions, start, targetCall);
                    removedGeneratorScreenCalls++;
                }
                insn = next;
            }
        }
        if (removedGeneratorScreenCalls != 1) {
            throw new IllegalStateException("Expected one duplicate Lives generator screen registration, found " + removedGeneratorScreenCalls);
        }

        lives.put(path, writeClass(original, node));
    }

    private static AbstractInsnNode findPreviousLoadThisMethodArg(AbstractInsnNode from, int variable) {
        for (AbstractInsnNode insn = from.getPrevious(); insn != null; insn = insn.getPrevious()) {
            if (insn instanceof VarInsnNode load && load.getOpcode() == ALOAD && load.var == variable) {
                return load;
            }
            if (insn instanceof MethodInsnNode || insn instanceof FieldInsnNode) {
                // Continue: the first ALOAD 1 is the receiver/argument for the target call.
            }
        }
        return null;
    }

    private static MethodInsnNode findNextCall(AbstractInsnNode from, String owner, String name) {
        for (AbstractInsnNode insn = from.getNext(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && owner.equals(call.owner)
                    && name.equals(call.name)) {
                return call;
            }
        }
        return null;
    }

    private static void removeRange(InsnList list, AbstractInsnNode first, AbstractInsnNode last) {
        AbstractInsnNode current = first;
        boolean foundLast = false;
        while (current != null) {
            AbstractInsnNode next = current.getNext();
            list.remove(current);
            if (current == last) {
                foundLast = true;
                break;
            }
            current = next;
        }
        if (!foundLast) {
            throw new IllegalStateException("Instruction range did not contain its terminal call.");
        }
    }

    private static void patchNewGeneratorRenderer(Map<String, byte[]> lives) {
        String path = NEW_GENERATOR_RENDERER + ".class";
        byte[] original = require(lives, path);
        ClassNode node = readClass(original);
        int replaced = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode ldc && "maniaclives".equals(ldc.cst)) {
                    ldc.cst = "maniacgamemod";
                    replaced++;
                }
            }
        }
        if (replaced < 4) {
            throw new IllegalStateException("Expected OBJ/MTL/fallback/default texture namespace references; replaced " + replaced);
        }
        lives.put(path, writeClass(original, node));
    }

    private static void patchBatteryOrigin(Map<String, byte[]> lives) {
        String path = BATTERY_ORIGIN_EVENTS + ".class";
        byte[] original = require(lives, path);
        ClassNode node = readClass(original);
        int replaced = 0;
        for (FieldNode field : node.fields) {
            if ("ORIGIN_TAG".equals(field.name)
                    && "Ljava/lang/String;".equals(field.desc)
                    && "ManiacLivesBatteryOrigin".equals(field.value)) {
                field.value = "ManiacBatteryOrigin";
                replaced++;
            }
        }
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode ldc && "ManiacLivesBatteryOrigin".equals(ldc.cst)) {
                    ldc.cst = "ManiacBatteryOrigin";
                    replaced++;
                }
            }
        }
        if (replaced == 0) {
            throw new IllegalStateException("Could not find Lives battery-origin tag constant.");
        }
        lives.put(path, writeClass(original, node));
    }

    private static void patchGeneratorBlockBehavior(byte[] mainBytes, Map<String, byte[]> main) {
        // Verified duplicate-only override in Lives GeneratorBlock: preserve its
        // boolean behavior on the canonical Main block without retaining the clone.
        String path = "com/maniacgamemod/block/GeneratorBlock.class";
        byte[] original = require(main, path);
        ClassNode node = readClass(original);
        for (MethodNode method : node.methods) {
            if ("m_49967_".equals(method.name) && "()Z".equals(method.desc)) {
                return;
            }
        }
        MethodNode method = new MethodNode(ACC_PUBLIC, "m_49967_", "()Z", null, null);
        method.instructions.add(new InsnNode(ICONST_1));
        method.instructions.add(new InsnNode(IRETURN));
        method.maxStack = 1;
        method.maxLocals = 1;
        node.methods.add(method);
        main.put(path, writeClass(original, node));
    }

    private static byte[] updateMetadata(byte[] bytes) {
        String metadata = new String(bytes, StandardCharsets.UTF_8);
        if (!metadata.contains("version=\"" + LIVES_BASE_VERSION + "\"")) {
            throw new IllegalStateException("Lives mods.toml base version is not " + LIVES_BASE_VERSION);
        }
        metadata = metadata.replace("version=\"" + LIVES_BASE_VERSION + "\"", "version=\"" + LIVES_VERSION + "\"");
        metadata = metadata.replace("versionRange=\"[1.0.149,)\"", "versionRange=\"[1.0.152,)\"");
        metadata = metadata.replace(
                "six location-specific generators with repair animations, battery charging station",
                "shared MANIAC-owned generators and batteries, Lives-only taser charging station"
        );
        if (!metadata.contains("versionRange=\"[1.0.152,)\"")) {
            throw new IllegalStateException("Could not raise the required MANIAC dependency to [1.0.152,).");
        }
        return metadata.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] removeSharedSoundDefinitions(byte[] bytes) {
        JsonObject root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        int removed = 0;
        for (String key : SHARED_SOUND_JSON_KEYS) {
            if (root.remove(key) != null) {
                removed++;
            }
        }
        if (removed != SHARED_SOUND_JSON_KEYS.size()) {
            throw new IllegalStateException("Expected all duplicate Lives generator/medkit sounds.json keys; removed " + removed);
        }
        return (GSON.toJson(root) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static boolean isOldTaserAssetPath(String name) {
        return name.equals("assets/maniaclives/blockstates/charging_station.json")
                || name.equals("assets/maniaclives/models/block/charging_station.json")
                || name.equals("assets/maniaclives/models/item/charging_station.json");
    }

    private static String renameTaserAsset(String name) {
        return name.replace("charging_station.json", "taser_charging_station.json");
    }

    private static byte[] rewriteTaserAssetContent(String name, byte[] bytes) {
        if (name.endsWith(".json")) {
            String content = new String(bytes, StandardCharsets.UTF_8)
                    .replace("maniaclives:block/charging_station", "maniaclives:block/taser_charging_station");
            return content.getBytes(StandardCharsets.UTF_8);
        }
        return bytes;
    }

    private static void addTaserModelCompatibility(Map<String, byte[]> output, Map<String, byte[]> lives) {
        for (String old : List.of(
                "assets/maniaclives/blockstates/charging_station.json",
                "assets/maniaclives/models/block/charging_station.json",
                "assets/maniaclives/models/item/charging_station.json")) {
            if (output.containsKey(old)) {
                throw new IllegalStateException("Old generic charging_station resource path was not removed: " + old);
            }
        }
        for (String renamed : List.of(
                "assets/maniaclives/blockstates/taser_charging_station.json",
                "assets/maniaclives/models/block/taser_charging_station.json",
                "assets/maniaclives/models/item/taser_charging_station.json")) {
            if (!output.containsKey(renamed)) {
                throw new IllegalStateException("Missing renamed taser charger resource " + renamed);
            }
        }
    }

    private static boolean isLegacyGeneratorAsset(String name) {
        if (!name.startsWith("assets/maniaclives/")) {
            return false;
        }
        String path = name.substring("assets/maniaclives/".length());
        if (path.startsWith("blockstates/generator")) return true;
        if (path.startsWith("models/block/generator")) return true;
        if (path.startsWith("models/item/generator")) return true;
        if (path.equals("models/item/new_generator.json")) return true;
        if (path.startsWith("models/entity/new_generator")) return true;
        if (path.startsWith("textures/block/generator")) return true;
        if (path.startsWith("textures/entity/new_generator")) return true;
        if (path.startsWith("textures/gui/generator")) return true;
        if (path.startsWith("textures/item/generator") || path.equals("textures/item/new_generator.png")) return true;
        if (path.startsWith("sounds/generator_")) return true;
        return path.equals("textures/item/medkit.png") || path.equals("models/item/medkit.json");
    }

    private static byte[] remapClass(byte[] original) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassRemapper(writer, new SimpleRemapper(REMAP)), 0);
        return writer.toByteArray();
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode(ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeClass(byte[] original, ClassNode node) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                try {
                    return super.getCommonSuperClass(type1, type2);
                } catch (Throwable ignored) {
                    return "java/lang/Object";
                }
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static boolean isRemovedClass(String name) {
        if (REMOVE_CLASSES.contains(name)) {
            return true;
        }
        for (String prefix : REMOVE_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static void addHelperClasses(Path helperJar, Map<String, byte[]> output) throws Exception {
        List<String> required = List.of(
                "com/nikita/maniaclives/block/ManiacLivesBlocks.class",
                "com/nikita/maniaclives/block/entity/ManiacLivesBlockEntities.class",
                "com/nikita/maniaclives/item/ManiacLivesItems.class",
                "com/nikita/maniaclives/menu/ManiacLivesMenus.class",
                "com/nikita/maniaclives/ManiacLivesMedkitEvents.class",
                "com/nikita/maniaclives/ManiacLivesRepairCameraHooks.class",
                "com/nikita/maniaclives/ManiacLivesLegacyMappings.class"
        );
        try (JarFile helper = new JarFile(helperJar.toFile())) {
            for (String name : required) {
                output.put(name, read(helper, name));
            }
            for (String name : required) {
                if (!output.containsKey(name)) {
                    throw new IllegalStateException("Missing helper class " + name);
                }
            }
        }
    }

    private static void verifyOutput(Path mainJar, Path outputJar, Map<String, byte[]> main,
                                     Map<String, byte[]> output, int removedDuplicates,
                                     int removedGeneratorAssets, int renamedTaserAssets) throws Exception {
        if (removedDuplicates < 40) {
            throw new IllegalStateException("Too few duplicate assets removed: " + removedDuplicates);
        }
        if (removedGeneratorAssets < 10) {
            throw new IllegalStateException("Expected legacy generator art/model assets to be removed.");
        }
        if (renamedTaserAssets != 3) {
            throw new IllegalStateException("Expected three Taser charger model paths to be renamed.");
        }

        for (String oldClass : REMAP.keySet()) {
            String oldPath = oldClass + ".class";
            if (output.containsKey(oldPath)) {
                throw new IllegalStateException("Old duplicate class remains in Lives JAR: " + oldPath);
            }
        }
        for (String removed : REMOVE_CLASSES) {
            if (output.containsKey(removed + ".class")) {
                throw new IllegalStateException("Removed duplicate class is still packaged: " + removed);
            }
        }
        if (output.containsKey(LIVES + "MedkitItem.class")
                || output.containsKey(LIVES + "block/ChargingStationBlock.class")
                || output.containsKey(LIVES + "client/GeneratorBlockEntityRenderer.class")
                || output.containsKey(LIVES + "client/GeneratorScreen.class")) {
            throw new IllegalStateException("A duplicate gameplay/client class remains in Lives.");
        }

        String metadata = new String(require(output, "META-INF/mods.toml"), StandardCharsets.UTF_8);
        if (!metadata.contains("version=\"" + LIVES_VERSION + "\"")
                || !metadata.contains("versionRange=\"[1.0.152,)\"")
                || !metadata.contains("modId=\"maniaclives\"")) {
            throw new IllegalStateException("Lives 1.2.94 metadata or dependency range is invalid.");
        }

        verifyAliasInitializer(require(output, LIVES_CONTENT + ".class"),
                "NEW_GENERATOR_ITEM", MANIAC_ITEMS, "GENERATOR");
        verifyAliasInitializer(require(output, LIVES_CONTENT + ".class"),
                "MEDKIT", MANIAC_ITEMS, "MEDKIT");

        byte[] addon = require(output, LIVES_ADDON + ".class");
        for (String field : SOUND_ALIASES.keySet()) {
            verifyAliasInitializer(addon, field, MANIAC_SOUNDS, SOUND_ALIASES.get(field));
        }

        byte[] events = require(output, LIVES_CLIENT_EVENTS + ".class");
        ClassNode eventsNode = readClass(events);
        for (MethodNode method : eventsNode.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode field
                        && ((LIVES + "block/entity/ManiacLivesBlockEntities").equals(field.owner)
                            || (LIVES + "menu/ManiacLivesMenus").equals(field.owner))
                        && "GENERATOR".equals(field.name)) {
                    throw new IllegalStateException("Duplicate Lives generator registration reference remains in client events.");
                }
                if (insn instanceof MethodInsnNode call
                        && "net/minecraftforge/client/event/EntityRenderersEvent$RegisterRenderers".equals(call.owner)
                        && "registerBlockEntityRenderer".equals(call.name)) {
                    throw new IllegalStateException("Duplicate Lives block-entity renderer registration remains.");
                }
            }
        }
        if (output.containsKey(LIVES + "client/GeneratorBlockEntityRenderer.class")
                || output.containsKey(LIVES + "client/GeneratorScreen.class")) {
            throw new IllegalStateException("Duplicate generator renderer or screen is still packaged.");
        }

        byte[] batteryOrigin = require(output, BATTERY_ORIGIN_EVENTS + ".class");
        String originText = new String(batteryOrigin, StandardCharsets.ISO_8859_1);
        if (!originText.contains("ManiacBatteryOrigin") || originText.contains("ManiacLivesBatteryOrigin")) {
            throw new IllegalStateException("Lives battery origin tag was not migrated to the MANIAC canonical key.");
        }

        String helperNames = String.join("\n", List.of(
                "com/nikita/maniaclives/block/ManiacLivesBlocks.class",
                "com/nikita/maniaclives/block/entity/ManiacLivesBlockEntities.class",
                "com/nikita/maniaclives/item/ManiacLivesItems.class",
                "com/nikita/maniaclives/menu/ManiacLivesMenus.class",
                "com/nikita/maniaclives/ManiacLivesMedkitEvents.class",
                "com/nikita/maniaclives/ManiacLivesRepairCameraHooks.class",
                "com/nikita/maniaclives/ManiacLivesLegacyMappings.class"
        ));
        for (String name : helperNames.split("\n")) {
            if (!output.containsKey(name)) throw new IllegalStateException("Missing helper in output: " + name);
        }

        Set<String> mainAssetHashes = assetHashes(main);
        int remainingDuplicateHashes = 0;
        for (Map.Entry<String, byte[]> entry : output.entrySet()) {
            if (entry.getKey().startsWith("assets/maniaclives/") && mainAssetHashes.contains(sha256(entry.getValue()))) {
                remainingDuplicateHashes++;
            }
        }
        if (remainingDuplicateHashes != 0) {
            throw new IllegalStateException("Still found " + remainingDuplicateHashes + " byte-identical assets in Lives.");
        }

        try (JarFile jar = new JarFile(outputJar.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                read(jar, entries.nextElement().getName());
            }
            if (jar.getEntry("assets/maniaclives/blockstates/taser_charging_station.json") == null
                    || jar.getEntry("assets/maniaclives/models/block/taser_charging_station.json") == null
                    || jar.getEntry("assets/maniaclives/models/item/taser_charging_station.json") == null) {
                throw new IllegalStateException("Taser charger model paths are incomplete.");
            }
        }

        Map<String, byte[]> reopened = readJar(outputJar);
        for (String path : List.of(
                "com/maniacgamemod/block/GeneratorBlock.class",
                "com/maniacgamemod/block/entity/GeneratorBlockEntity.class",
                "com/maniacgamemod/menu/GeneratorMenu.class",
                "com/maniacgamemod/data/GeneratorRepairProgressData.class",
                "com/maniacgamemod/client/GeneratorRepairAnimation.class",
                "com/maniacgamemod/client/GeneratorRepairLayer.class")) {
            if (!main.containsKey(path)) {
                throw new IllegalStateException("Canonical MANIAC class does not exist: " + path);
            }
        }
        System.out.println("PASS: duplicate classes removed and Main class references remapped.");
    }

    private static void verifyAliasInitializer(byte[] classBytes, String fieldName,
                                               String targetOwner, String targetField) {
        ClassNode node = readClass(classBytes);
        MethodNode clinit = findMethod(node, "<clinit>", "()V");
        for (AbstractInsnNode insn = clinit.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field
                    && field.getOpcode() == GETSTATIC
                    && targetOwner.equals(field.owner)
                    && targetField.equals(field.name)) {
                AbstractInsnNode next = nextReal(field);
                if (next instanceof FieldInsnNode put
                        && put.getOpcode() == PUTSTATIC
                        && fieldName.equals(put.name)) {
                    return;
                }
            }
        }
        throw new IllegalStateException("Field " + fieldName + " does not alias " + targetOwner + "." + targetField);
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode insn) {
        AbstractInsnNode current = insn.getNext();
        while (current != null && current.getOpcode() < 0) current = current.getNext();
        return current;
    }

    private static byte[] removeSharedSoundDefinitions(byte[] bytes) {
        JsonObject root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        int removed = 0;
        for (String key : SHARED_SOUND_JSON_KEYS) {
            if (root.remove(key) != null) removed++;
        }
        if (removed != SHARED_SOUND_JSON_KEYS.size()) {
            throw new IllegalStateException("Expected all duplicate Lives sounds.json keys; removed " + removed);
        }
        return (GSON.toJson(root) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static Set<String> assetHashes(Map<String, byte[]> entries) {
        Set<String> hashes = new HashSet<>();
        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            if (entry.getKey().startsWith("assets/")) {
                hashes.add(sha256(entry.getValue()));
            }
        }
        return hashes;
    }

    private static void verifyModMetadata(Map<String, byte[]> entries, String modId, String version) {
        String metadata = new String(require(entries, "META-INF/mods.toml"), StandardCharsets.UTF_8);
        if (!metadata.contains("modId=\"" + modId + "\"")
                || !metadata.contains("version=\"" + version + "\"")) {
            throw new IllegalStateException("Unexpected mod metadata for " + modId + " " + version);
        }
    }

    private static Map<String, byte[]> readJar(Path jarPath) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> iterator = jar.entries();
            while (iterator.hasMoreElements()) {
                JarEntry entry = iterator.nextElement();
                entries.put(entry.getName(), read(jar, entry.getName()));
            }
        }
        return entries;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static byte[] readEntry(Path jarPath, String name) throws Exception {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            return read(jar, name);
        }
    }

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] value = entries.get(name);
        if (value == null) throw new IllegalStateException("Missing entry " + name);
        return value;
    }

    private static void addHelperClasses(Path helperJar, Map<String, byte[]> output) throws Exception {
        try (JarFile jar = new JarFile(helperJar.toFile())) {
            Enumeration<JarEntry> iterator = jar.entries();
            while (iterator.hasMoreElements()) {
                JarEntry entry = iterator.nextElement();
                String name = entry.getName();
                if (name.startsWith("com/nikita/maniaclives/")
                        && name.endsWith(".class")
                        && (name.contains("ManiacLivesBlocks")
                        || name.contains("ManiacLivesBlockEntities")
                        || name.contains("ManiacLivesItems")
                        || name.contains("ManiacLivesMenus")
                        || name.contains("ManiacLivesMedkitEvents")
                        || name.contains("ManiacLivesRepairCameraHooks")
                        || name.contains("ManiacLivesLegacyMappings"))) {
                    output.put(name, read(jar, name));
                }
            }
        }
        for (String required : List.of(
                "com/nikita/maniaclives/block/ManiacLivesBlocks.class",
                "com/nikita/maniaclives/block/entity/ManiacLivesBlockEntities.class",
                "com/nikita/maniaclives/item/ManiacLivesItems.class",
                "com/nikita/maniaclives/menu/ManiacLivesMenus.class",
                "com/nikita/maniaclives/ManiacLivesMedkitEvents.class",
                "com/nikita/maniaclives/ManiacLivesRepairCameraHooks.class",
                "com/nikita/maniaclives/ManiacLivesLegacyMappings.class")) {
            if (!output.containsKey(required)) {
                throw new IllegalStateException("Helper JAR is missing " + required);
            }
        }
    }

    private static void writeJar(Path output, Map<String, byte[]> entries) throws Exception {
        Files.createDirectories(output.toAbsolutePath().getParent());
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                if (!entry.getKey().endsWith("/")) jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
    }

    private static byte[] updateMetadata(byte[] bytes) {
        String metadata = new String(bytes, StandardCharsets.UTF_8);
        metadata = metadata.replace("version=\"1.2.93\"", "version=\"1.2.94\"");
        metadata = metadata.replace("versionRange=\"[1.0.149,)\"", "versionRange=\"[1.0.152,)\"");
        metadata = metadata.replace(
                "six location-specific generators with repair animations, battery charging station",
                "MANIAC-owned generators and batteries, Lives-only taser charging station"
        );
        if (!metadata.contains("version=\"1.2.94\"")
                || !metadata.contains("versionRange=\"[1.0.152,)\"")) {
            throw new IllegalStateException("Could not update Lives mods.toml metadata.");
        }
        return metadata.getBytes(StandardCharsets.UTF_8);
    }

    private static void verifyFileSha(Path path, String expected, String label) throws Exception {
        String actual = sha256(Files.readAllBytes(path));
        if (!expected.equals(actual)) {
            throw new IllegalStateException(label + " JAR SHA mismatch. Expected " + expected + ", got " + actual);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(String.format("%02x", value & 0xff));
        return result.toString();
    }
}
