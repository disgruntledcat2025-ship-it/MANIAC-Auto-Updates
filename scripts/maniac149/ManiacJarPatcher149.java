package com.nikita.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ManiacJarPatcher149 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String MAIN = "com/maniacgamemod/ManiacGameMod";
    private static final String MAIN_CLASS = MAIN + ".class";
    private static final String API = "com/maniacgamemod/api/ManiacIntegration";
    private static final String API_ENUM = API + "$Operation";
    private static final String API_ENUM_DESC = "L" + API_ENUM + ";";
    private static final String API_LIVES = API + "$LivesApi";
    private static final String ROUND_INTEGRITY = "com/maniacgamemod/RoundIntegrityHooksExtra";
    private static final String GENERATOR_BLOCK_ENTITY = "com/maniacgamemod/block/entity/GeneratorBlockEntity";
    private static final String API_GAME = "com/maniacgamemod/api/ManiacGameApi";
    private static final String BASE_VERSION = "1.0.148";
    private static final String NEW_VERSION = "1.0.149";

    private static final String OLD_VOID_DESC =
            "(Ljava/lang/String;[Ljava/lang/Class;[Ljava/lang/Object;)V";
    private static final String OLD_INT_DESC =
            "(Ljava/lang/String;[Ljava/lang/Class;I[Ljava/lang/Object;)I";
    private static final String OLD_FLOAT_DESC =
            "(Ljava/lang/String;[Ljava/lang/Class;F[Ljava/lang/Object;)F";
    private static final String NEW_VOID_DESC =
            "(" + API_ENUM_DESC + "[Ljava/lang/Class;[Ljava/lang/Object;)V";
    private static final String NEW_INT_DESC =
            "(" + API_ENUM_DESC + "[Ljava/lang/Class;I[Ljava/lang/Object;)I";
    private static final String NEW_FLOAT_DESC =
            "(" + API_ENUM_DESC + "[Ljava/lang/Class;F[Ljava/lang/Object;)F";

    private static final Map<String, String> OPERATIONS = Map.ofEntries(
            Map.entry("getManiacTrapCount", "GET_MANIAC_TRAP_COUNT"),
            Map.entry("getManiacAbilityCooldownBonusTicks", "GET_MANIAC_ABILITY_COOLDOWN_BONUS_TICKS"),
            Map.entry("getManiacAbilityCooldownMultiplier", "GET_MANIAC_ABILITY_COOLDOWN_MULTIPLIER"),
            Map.entry("getManiacAbilityDurationMultiplier", "GET_MANIAC_ABILITY_DURATION_MULTIPLIER"),
            Map.entry("getManiacAbilityUsesBonus", "GET_MANIAC_ABILITY_USES_BONUS"),
            Map.entry("getManiacTrapCountAtLevel", "GET_MANIAC_TRAP_COUNT_AT_LEVEL"),
            Map.entry("getManiacAbilityUsesBonusAtLevel", "GET_MANIAC_ABILITY_USES_BONUS_AT_LEVEL"),
            Map.entry("beginQuestRound", "BEGIN_QUEST_ROUND"),
            Map.entry("recordManiacAbility", "RECORD_MANIAC_ABILITY"),
            Map.entry("awardSurvivorVictory", "AWARD_SURVIVOR_VICTORY"),
            Map.entry("awardTopGeneratorRepair", "AWARD_TOP_GENERATOR_REPAIR"),
            Map.entry("recordManiacTrap", "RECORD_MANIAC_TRAP"),
            Map.entry("recordManiacKill", "RECORD_MANIAC_KILL")
    );

    private ManiacJarPatcher149() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("base.jar output.jar compiled-api-classes-dir");
        }

        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Path apiClasses = Path.of(args[2]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String metadata = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + BASE_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact MANIAC " + BASE_VERSION + " base.");
            }
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        Set<String> changedEntries = new LinkedHashSet<>();
        Map<String, Integer> operationCounts = new LinkedHashMap<>();
        for (String name : OPERATIONS.keySet()) operationCounts.put(name, 0);

        for (Map.Entry<String, byte[]> entry : original.entrySet()) {
            if (!entry.getKey().endsWith(".class")) continue;
            byte[] transformed = patchMainClass(entry.getValue(), entry.getKey(), operationCounts);
            if (transformed != null) {
                result.put(entry.getKey(), transformed);
                changedEntries.add(entry.getKey());
            }
        }

        for (Map.Entry<String, Integer> entry : operationCounts.entrySet()) {
            if (entry.getValue() != 1) {
                throw new IllegalStateException("Expected one call site for " + entry.getKey()
                        + ", found " + entry.getValue());
            }
        }

        byte[] apiGame = createManiacGameApi();
        addApiClass(result, changedEntries, apiClasses, "com/maniacgamemod/api/ManiacIntegration.class");
        addApiClass(result, changedEntries, apiClasses, "com/maniacgamemod/api/ManiacIntegration$Operation.class");
        addApiClass(result, changedEntries, apiClasses, "com/maniacgamemod/api/ManiacIntegration$LivesApi.class");
        addApiClass(result, changedEntries, apiClasses, "com/maniacgamemod/api/ManiacIntegration$EmptyLivesApi.class");
        if (result.containsKey(API_GAME + ".class")) {
            throw new IllegalStateException("ManiacGameApi already exists in base JAR.");
        }
        result.put(API_GAME + ".class", apiGame);
        changedEntries.add(API_GAME + ".class");

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        metadata = metadata.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        metadata = removeLivesDependency(metadata);
        result.put(META, metadata.getBytes(StandardCharsets.UTF_8));
        changedEntries.add(META);

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        verifyJar(base, output, original, result, changedEntries, operationCounts);
        System.out.println("PASS: all 13 MANIAC-to-Lives call sites now use Operation enum constants.");
        System.out.println("PASS: no reflection remains in the Lives server bridge helpers, icicle penalty, or generator callbacks.");
        System.out.println("PASS: a typed LivesApi interface and registration facade are packaged in MANIAC.");
        System.out.println("PASS: ManiacGameApi exposes the two core callbacks without reflection.");
        System.out.println("PASS: MANIAC no longer declares a hard dependency on Maniac Lives.");
        System.out.println("PASS: only integration-related classes, API classes, and mods.toml changed.");
    }

    private static byte[] patchMainClass(byte[] bytes, String entryName,
                                         Map<String, Integer> operationCounts) {
        ClassNode node = readClass(bytes);
        boolean changed = false;

        if (MAIN_CLASS.equals(entryName)) {
            changed |= patchDirectSurvivorVictory(node, operationCounts);
            changed |= replaceBridgeMethods(node);
        } else if ((ROUND_INTEGRITY + ".class").equals(entryName)) {
            changed |= patchRoundIntegrityHooks(node);
        } else if ((GENERATOR_BLOCK_ENTITY + ".class").equals(entryName)) {
            changed |= patchGeneratorBlockEntity(node);
        }

        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();

                if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String operation
                        && OPERATIONS.containsKey(operation)) {
                    String enumField = OPERATIONS.get(operation);
                    method.instructions.set(insn, new FieldInsnNode(GETSTATIC, API_ENUM,
                            enumField, API_ENUM_DESC));
                    operationCounts.put(operation, operationCounts.get(operation) + 1);
                    changed = true;
                } else if (insn instanceof MethodInsnNode call && MAIN.equals(call.owner)) {
                    String newName = switch (call.name) {
                        case "callLivesBridge" -> "callLivesApi";
                        case "callLivesBridgeInt" -> "callLivesApiInt";
                        case "callLivesBridgeFloat" -> "callLivesApiFloat";
                        default -> null;
                    };
                    if (newName != null) {
                        String newDesc;
                        if (OLD_VOID_DESC.equals(call.desc)) newDesc = NEW_VOID_DESC;
                        else if (OLD_INT_DESC.equals(call.desc)) newDesc = NEW_INT_DESC;
                        else if (OLD_FLOAT_DESC.equals(call.desc)) newDesc = NEW_FLOAT_DESC;
                        else throw new IllegalStateException("Unexpected bridge descriptor: " + call.desc);
                        call.name = newName;
                        call.desc = newDesc;
                        changed = true;
                    }
                }
                insn = next;
            }
        }

        if (!changed) return null;
        return writeClass(bytes, node);
    }

    private static boolean patchDirectSurvivorVictory(ClassNode node,
                                                       Map<String, Integer> operationCounts) {
        MethodNode method = findMethod(node, "startSurvivorVictory",
                "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;)V");
        LdcInsnNode className = null;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LdcInsnNode ldc
                    && "com.nikita.maniaclives.LivesHandler".equals(ldc.cst)) {
                className = ldc;
                break;
            }
        }
        if (className == null) {
            throw new IllegalStateException("Direct LivesHandler reflection was not found in startSurvivorVictory.");
        }

        TryCatchBlockNode selected = null;
        for (TryCatchBlockNode block : method.tryCatchBlocks) {
            if (contains(method.instructions, block.start, className, block.end)) {
                if (selected != null) {
                    throw new IllegalStateException("Multiple exception regions cover startSurvivorVictory Lives reflection.");
                }
                selected = block;
            }
        }
        if (selected == null) {
            throw new IllegalStateException("Could not locate the reflective exception region in startSurvivorVictory.");
        }

        LabelNode start = selected.start;
        LabelNode end = selected.end;
        LabelNode handler = selected.handler;
        JumpInsnNode normalJump = null;
        for (AbstractInsnNode insn = end.getNext(); insn != null && insn != handler; insn = insn.getNext()) {
            if (insn instanceof JumpInsnNode jump && jump.getOpcode() == GOTO) {
                normalJump = jump;
                break;
            }
        }
        if (normalJump == null) {
            throw new IllegalStateException("Could not locate normal-flow jump after startSurvivorVictory reflection.");
        }
        LabelNode join = normalJump.label;

        // Remove the reflective try body while retaining its boundary labels for debug metadata.
        for (AbstractInsnNode insn = start.getNext(); insn != null && insn != end; ) {
            AbstractInsnNode next = insn.getNext();
            method.instructions.remove(insn);
            insn = next;
        }

        InsnList directCall = new InsnList();
        directCall.add(new FieldInsnNode(GETSTATIC, API_ENUM, "AWARD_SURVIVOR_VICTORY", API_ENUM_DESC));
        directCall.add(new InsnNode(ICONST_1));
        directCall.add(new TypeInsnNode(ANEWARRAY, "java/lang/Object"));
        directCall.add(new InsnNode(DUP));
        directCall.add(new InsnNode(ICONST_0));
        directCall.add(new VarInsnNode(ALOAD, 0));
        directCall.add(new InsnNode(AASTORE));
        directCall.add(new MethodInsnNode(INVOKESTATIC, API, "callVoid",
                "(" + API_ENUM_DESC + "[Ljava/lang/Object;)V", false));
        method.instructions.insert(start, directCall);

        method.tryCatchBlocks.removeIf(block -> block.start == start
                && block.end == end && block.handler == handler);

        // The old catch target contained only ASTORE and a jump to the normal join.
        for (AbstractInsnNode insn = handler.getNext(); insn != null && insn != join; ) {
            AbstractInsnNode next = insn.getNext();
            method.instructions.remove(insn);
            insn = next;
        }

        operationCounts.put("awardSurvivorVictory",
                operationCounts.getOrDefault("awardSurvivorVictory", 0) + 1);
        return true;
    }

    private static boolean patchRoundIntegrityHooks(ClassNode node) {
        MethodNode method = findMethod(node, "consumeIcicleLife",
                "(Lnet/minecraft/server/level/ServerPlayer;Ljava/util/UUID;)V");
        LdcInsnNode className = null;
        MethodInsnNode classForName = null;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LdcInsnNode ldc
                    && "com.nikita.maniaclives.LivesHandler".equals(ldc.cst)) {
                className = ldc;
                break;
            }
        }
        if (className == null) {
            throw new IllegalStateException("RoundIntegrityHooksExtra is missing its LivesHandler class reference.");
        }
        for (AbstractInsnNode insn = className.getNext(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call && "java/lang/Class".equals(call.owner)
                    && "forName".equals(call.name)
                    && "(Ljava/lang/String;)Ljava/lang/Class;".equals(call.desc)) {
                classForName = call;
                break;
            }
        }
        if (classForName == null) {
            throw new IllegalStateException("RoundIntegrityHooksExtra could not resolve the LivesHandler Class.forName call.");
        }

        // Keep the old local slot and call shape, but pass null as an ignored Class token.
        method.instructions.set(className, new InsnNode(ACONST_NULL));
        method.instructions.remove(classForName);

        Map<String, String> operations = Map.ofEntries(
                Map.entry("isManaged", "IS_MANAGED"),
                Map.entry("active", "IS_ACTIVE"),
                Map.entry("downed", "IS_DOWNED"),
                Map.entry("lifeUnits", "LIFE_UNITS"),
                Map.entry("maxLifeUnits", "MAX_LIFE_UNITS"),
                Map.entry("data", "PLAYER_DATA"),
                Map.entry("save", "SAVE_PLAYER_DATA"),
                Map.entry("enterDowned", "ENTER_DOWNED"),
                Map.entry("sync", "SYNC_PLAYER")
        );
        Map<String, Integer> seen = new java.util.LinkedHashMap<>();
        for (String name : operations.keySet()) seen.put(name, 0);
        String oldCallDesc = "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;[Ljava/lang/Object;)Ljava/lang/Object;";
        String newCallDesc = "(Ljava/lang/Class;" + API_ENUM_DESC + "[Ljava/lang/Class;[Ljava/lang/Object;)Ljava/lang/Object;";
        int rewrittenCalls = 0;

        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
            AbstractInsnNode next = insn.getNext();
            if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String name
                    && operations.containsKey(name)) {
                method.instructions.set(insn, new FieldInsnNode(GETSTATIC, API_ENUM,
                        operations.get(name), API_ENUM_DESC));
                seen.put(name, seen.get(name) + 1);
            } else if (insn instanceof MethodInsnNode call
                    && ROUND_INTEGRITY.equals(call.owner)
                    && "invokeLives".equals(call.name) && oldCallDesc.equals(call.desc)) {
                call.owner = API;
                call.name = "callObject";
                call.desc = newCallDesc;
                rewrittenCalls++;
            }
            insn = next;
        }

        for (Map.Entry<String, Integer> entry : seen.entrySet()) {
            if (entry.getValue() != 1) {
                throw new IllegalStateException("Expected exactly one icicle API operation " + entry.getKey()
                        + ", found " + entry.getValue());
            }
        }
        if (rewrittenCalls != 9) {
            throw new IllegalStateException("Expected nine typed invokeLives replacements, found " + rewrittenCalls);
        }

        String invokeLivesDesc = oldCallDesc;
        MethodNode obsoleteBridge = null;
        for (MethodNode candidate : node.methods) {
            if ("invokeLives".equals(candidate.name) && invokeLivesDesc.equals(candidate.desc)) {
                obsoleteBridge = candidate;
                break;
            }
        }
        if (obsoleteBridge == null) {
            throw new IllegalStateException("RoundIntegrityHooksExtra invokeLives bridge method was not found.");
        }
        node.methods.remove(obsoleteBridge);
        return true;
    }

    private static boolean patchGeneratorBlockEntity(ClassNode node) {
        patchGeneratorChargeMultiplier(node);
        patchGeneratorRepairNotification(node);
        return true;
    }

    private static void patchGeneratorChargeMultiplier(ClassNode node) {
        MethodNode method = findMethod(node, "getBatteryChargeMultiplier",
                "(Lnet/minecraft/world/level/Level;)D");
        LdcInsnNode className = null;
        MethodInsnNode reflectInvoke = null;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LdcInsnNode ldc
                    && "com.nikita.maniaclives.LivesHandler".equals(ldc.cst)) {
                className = ldc;
                break;
            }
        }
        if (className == null) {
            throw new IllegalStateException("GeneratorBlockEntity is missing its LivesHandler class reference.");
        }
        for (AbstractInsnNode insn = className.getNext(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && "java/lang/reflect/Method".equals(call.owner)
                    && "invoke".equals(call.name)
                    && "(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;".equals(call.desc)) {
                reflectInvoke = call;
                break;
            }
        }
        if (reflectInvoke == null) {
            throw new IllegalStateException("GeneratorBlockEntity getBatteryChargeMultiplier reflection invoke was not found.");
        }

        AbstractInsnNode lastArrayStore = previousOpcodeInsn(reflectInvoke);
        if (lastArrayStore == null || lastArrayStore.getOpcode() != AASTORE) {
            throw new IllegalStateException("Could not identify the generator multiplier argument array.");
        }
        AbstractInsnNode ownerLoad = previousOpcodeInsn(lastArrayStore);
        if (!(ownerLoad instanceof VarInsnNode ownerVar) || ownerVar.getOpcode() != ALOAD) {
            throw new IllegalStateException("Could not identify the ServerPlayer local for generator multiplier.");
        }
        int ownerLocal = ownerVar.var;

        int targetIndex = instructionIndex(method.instructions, className);
        if (targetIndex < 0) throw new IllegalStateException("Could not index generator class reference.");
        LabelNode fallback = new LabelNode();
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null && insn != className; insn = insn.getNext()) {
            if (insn instanceof JumpInsnNode jump
                    && instructionIndex(method.instructions, jump.label) >= targetIndex) {
                jump.label = fallback;
            }
        }

        // Preserve all original guard/owner-lookup instructions, then switch to the typed API.
        for (AbstractInsnNode insn = className; insn != null; ) {
            AbstractInsnNode next = insn.getNext();
            method.instructions.remove(insn);
            insn = next;
        }
        method.tryCatchBlocks.clear();
        if (method.localVariables != null) method.localVariables.clear();

        InsnList body = new InsnList();
        body.add(new MethodInsnNode(INVOKESTATIC, API, "livesApi", "()L" + API_LIVES + ";", false));
        body.add(new VarInsnNode(ALOAD, ownerLocal));
        body.add(new MethodInsnNode(INVOKEINTERFACE, API_LIVES, "getGeneratorChargeMultiplier",
                "(Ljava/lang/Object;)D", true));
        body.add(new InsnNode(DCONST_1));
        body.add(new MethodInsnNode(INVOKESTATIC, "java/lang/Math", "max", "(DD)D", false));
        body.add(new LdcInsnNode(Double.valueOf(3.0d)));
        body.add(new MethodInsnNode(INVOKESTATIC, "java/lang/Math", "min", "(DD)D", false));
        body.add(new InsnNode(DRETURN));
        body.add(fallback);
        body.add(new InsnNode(DCONST_1));
        body.add(new InsnNode(DRETURN));
        method.instructions.add(body);
        method.maxStack = 0;
        method.maxLocals = 0;
    }

    private static void patchGeneratorRepairNotification(ClassNode node) {
        MethodNode method = findMethod(node, "notifyRepairOwner",
                "(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/server/level/ServerPlayer;)V");
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        if (method.localVariables != null) method.localVariables.clear();

        method.instructions.add(new MethodInsnNode(INVOKESTATIC, API, "livesApi",
                "()L" + API_LIVES + ";", false));
        method.instructions.add(new VarInsnNode(ALOAD, 3));
        method.instructions.add(new VarInsnNode(ALOAD, 2));
        method.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "net/minecraft/core/BlockPos",
                "m_7949_", "()Lnet/minecraft/core/BlockPos;", false));
        method.instructions.add(new MethodInsnNode(INVOKEINTERFACE, API_LIVES,
                "recordGeneratorRepair", "(Ljava/lang/Object;Ljava/lang/Object;)V", true));
        method.instructions.add(new InsnNode(RETURN));
        method.maxStack = 0;
        method.maxLocals = 0;
    }

    private static AbstractInsnNode previousOpcodeInsn(AbstractInsnNode from) {
        AbstractInsnNode current = from == null ? null : from.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }

    private static int instructionIndex(InsnList instructions, AbstractInsnNode target) {
        int index = 0;
        for (AbstractInsnNode insn = instructions.getFirst(); insn != null; insn = insn.getNext(), index++) {
            if (insn == target) return index;
        }
        return -1;
    }

    private static boolean contains(InsnList instructions, LabelNode start,
                                    AbstractInsnNode target, LabelNode end) {
        boolean inside = false;
        for (AbstractInsnNode insn = instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn == start) inside = true;
            if (insn == target) return inside;
            if (insn == end) return false;
        }
        return false;
    }

    private static boolean replaceBridgeMethods(ClassNode node) {
        boolean changed = false;
        MethodNode voidBridge = findMethod(node, "callLivesBridge", OLD_VOID_DESC);
        MethodNode intBridge = findMethod(node, "callLivesBridgeInt", OLD_INT_DESC);
        MethodNode floatBridge = findMethod(node, "callLivesBridgeFloat", OLD_FLOAT_DESC);

        rewriteBridge(voidBridge, "callLivesApi", NEW_VOID_DESC,
                new InsnList() {{
                    add(new VarInsnNode(ALOAD, 0));
                    add(new VarInsnNode(ALOAD, 2));
                    add(new MethodInsnNode(INVOKESTATIC, API, "callVoid",
                            "(" + API_ENUM_DESC + "[Ljava/lang/Object;)V", false));
                    add(new InsnNode(RETURN));
                }});

        rewriteBridge(intBridge, "callLivesApiInt", NEW_INT_DESC,
                new InsnList() {{
                    add(new VarInsnNode(ALOAD, 0));
                    add(new VarInsnNode(ILOAD, 2));
                    add(new VarInsnNode(ALOAD, 3));
                    add(new MethodInsnNode(INVOKESTATIC, API, "callInt",
                            "(" + API_ENUM_DESC + "I[Ljava/lang/Object;)I", false));
                    add(new InsnNode(IRETURN));
                }});

        rewriteBridge(floatBridge, "callLivesApiFloat", NEW_FLOAT_DESC,
                new InsnList() {{
                    add(new VarInsnNode(ALOAD, 0));
                    add(new VarInsnNode(FLOAD, 2));
                    add(new VarInsnNode(ALOAD, 3));
                    add(new MethodInsnNode(INVOKESTATIC, API, "callFloat",
                            "(" + API_ENUM_DESC + "F[Ljava/lang/Object;)F", false));
                    add(new InsnNode(FRETURN));
                }});
        changed = true;
        return changed;
    }

    private static void rewriteBridge(MethodNode method, String newName, String newDesc,
                                      InsnList body) {
        method.name = newName;
        method.desc = newDesc;
        method.instructions.clear();
        method.instructions.add(body);
        method.tryCatchBlocks.clear();
        if (method.localVariables != null) method.localVariables.clear();
        method.maxLocals = 0;
        method.maxStack = 0;
    }

    private static byte[] createManiacGameApi() {
        ClassNode node = new ClassNode(ASM9);
        node.version = V17;
        node.access = ACC_PUBLIC | ACC_FINAL | ACC_SUPER;
        node.name = API_GAME;
        node.superName = "java/lang/Object";

        MethodNode ctor = new MethodNode(ACC_PRIVATE, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        node.methods.add(ctor);

        MethodNode apply = new MethodNode(ACC_PUBLIC | ACC_STATIC, "applyManiacSpecializationLoadout",
                "(Ljava/lang/Object;)V", null, null);
        LabelNode applyDone = new LabelNode();
        apply.instructions.add(new VarInsnNode(ALOAD, 0));
        apply.instructions.add(new JumpInsnNode(IFNULL, applyDone));
        apply.instructions.add(new VarInsnNode(ALOAD, 0));
        apply.instructions.add(new TypeInsnNode(CHECKCAST, "net/minecraft/server/level/ServerPlayer"));
        apply.instructions.add(new MethodInsnNode(INVOKESTATIC, MAIN, "applyManiacSpecializationLoadout",
                "(Lnet/minecraft/server/level/ServerPlayer;)V", false));
        apply.instructions.add(applyDone);
        apply.instructions.add(new InsnNode(RETURN));
        node.methods.add(apply);

        MethodNode refresh = new MethodNode(ACC_PUBLIC | ACC_STATIC, "refreshManiacSpecializationUpgrade",
                "(Ljava/lang/Object;I)V", null, null);
        LabelNode refreshDone = new LabelNode();
        refresh.instructions.add(new VarInsnNode(ALOAD, 0));
        refresh.instructions.add(new JumpInsnNode(IFNULL, refreshDone));
        refresh.instructions.add(new VarInsnNode(ALOAD, 0));
        refresh.instructions.add(new TypeInsnNode(CHECKCAST, "net/minecraft/server/level/ServerPlayer"));
        refresh.instructions.add(new VarInsnNode(ILOAD, 1));
        refresh.instructions.add(new MethodInsnNode(INVOKESTATIC, MAIN, "refreshManiacSpecializationUpgrade",
                "(Lnet/minecraft/server/level/ServerPlayer;I)V", false));
        refresh.instructions.add(refreshDone);
        refresh.instructions.add(new InsnNode(RETURN));
        node.methods.add(refresh);

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static void addApiClass(Map<String, byte[]> result, Set<String> changed,
                                    Path root, String entryName) throws Exception {
        if (result.containsKey(entryName)) throw new IllegalStateException("API class already exists: " + entryName);
        Path file = root.resolve(entryName);
        if (!Files.isRegularFile(file)) throw new IllegalStateException("Missing compiled API class: " + file);
        result.put(entryName, Files.readAllBytes(file));
        changed.add(entryName);
    }

    private static String removeLivesDependency(String metadata) {
        Pattern dependency = Pattern.compile(
                "(?ms)^\\[\\[dependencies\\.maniacgamemod\\]\\]\\R"
              + "modId=\"maniaclives\"\\R"
              + "mandatory=true\\R"
              + "versionRange=\"[^\"]*\"\\R"
              + "ordering=\"[^\"]*\"\\R"
              + "side=\"[^\"]*\"\\R?");
        Matcher matcher = dependency.matcher(metadata);
        String result = matcher.replaceAll("");
        if (result.equals(metadata)) {
            throw new IllegalStateException("Could not find the existing mandatory Maniac Lives dependency block.");
        }
        if (result.contains("modId=\"maniaclives\"")) {
            throw new IllegalStateException("A Maniac Lives dependency declaration remains in MANIAC metadata.");
        }
        return result;
    }

    private static MethodNode findMethod(ClassNode owner, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method " + name + descriptor);
                found = method;
            }
        }
        if (found == null) throw new IllegalStateException("Missing method " + name + descriptor);
        return found;
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode(ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeClass(byte[] original, ClassNode node) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override protected String getCommonSuperClass(String type1, String type2) {
                try { return super.getCommonSuperClass(type1, type2); }
                catch (Throwable ignored) { return "java/lang/Object"; }
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
    }

    private static int count(String text, String needle) {
        int count = 0, index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) { count++; index += needle.length(); }
        return count;
    }

    private static void verifyJar(Path base, Path output, Map<String, byte[]> original,
                                  Map<String, byte[]> expected, Set<String> changed,
                                  Map<String, Integer> operationCounts) throws Exception {
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            String metadata = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + NEW_VERSION + "\"") != 1)
                throw new IllegalStateException("Output MANIAC version mismatch.");
            if (metadata.contains("modId=\"maniaclives\""))
                throw new IllegalStateException("MANIAC still depends on Maniac Lives.");
            if (after.size() != before.size() + 5)
                throw new IllegalStateException("Unexpected JAR entry count: " + before.size() + " -> " + after.size());

            for (String name : original.keySet()) {
                byte[] actual = read(after, name);
                if (!changed.contains(name) && !java.util.Arrays.equals(original.get(name), actual))
                    throw new IllegalStateException("Unexpected original entry changed: " + name);
                if (changed.contains(name) && !java.util.Arrays.equals(expected.get(name), actual))
                    throw new IllegalStateException("Transformed entry mismatch: " + name);
            }
            for (String name : changed) {
                if (!original.containsKey(name) && !java.util.Arrays.equals(expected.get(name), read(after, name)))
                    throw new IllegalStateException("New API entry mismatch: " + name);
            }

            int enumLoads = 0;
            int oldBridgeRefs = 0;
            int targetReflectionRefs = 0;
            java.util.List<String> remainingReflectionSites = new java.util.ArrayList<>();
            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (!entry.getName().endsWith(".class")) {
                    read(after, entry.getName());
                    continue;
                }
                ClassNode node = readClass(read(after, entry.getName()));
                for (MethodNode method : node.methods) {
                    for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (!entry.getName().startsWith("com/maniacgamemod/api/")
                                && insn instanceof FieldInsnNode field && field.getOpcode() == GETSTATIC
                                && API_ENUM.equals(field.owner)) enumLoads++;
                        if (insn instanceof MethodInsnNode call) {
                            if (MAIN.equals(call.owner) && call.name.startsWith("callLivesBridge")) oldBridgeRefs++;
                            if ("java/lang/Class".equals(call.owner) && "forName".equals(call.name)
                                    && "(Ljava/lang/String;)Ljava/lang/Class;".equals(call.desc)) {
                                AbstractInsnNode prev = insn.getPrevious();
                                while (prev != null && prev.getOpcode() < 0) prev = prev.getPrevious();
                                if (prev instanceof LdcInsnNode ldc && "com.nikita.maniaclives.LivesHandler".equals(ldc.cst)) {
                                    targetReflectionRefs++;
                                    remainingReflectionSites.add(entry.getName() + "#" + method.name + method.desc);
                                }
                            }
                        }
                    }
                }
            }
            if (oldBridgeRefs != 0) throw new IllegalStateException("Old string-based bridge invocations remain: " + oldBridgeRefs);
            if (targetReflectionRefs != 0) throw new IllegalStateException("Class.forName(LivesHandler) remains: " + targetReflectionRefs + " at " + remainingReflectionSites);
            if (enumLoads != 22) throw new IllegalStateException("Expected 22 typed operation enum loads, found " + enumLoads);
            for (Map.Entry<String, Integer> item : operationCounts.entrySet()) {
                if (item.getValue() != 1) throw new IllegalStateException("Operation site count changed: " + item);
            }
            read(after, API_GAME + ".class");
        }
    }
}
