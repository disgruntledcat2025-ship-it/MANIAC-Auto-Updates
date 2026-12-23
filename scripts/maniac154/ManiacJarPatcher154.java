package com.maniacgamemod.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class ManiacJarPatcher154 implements Opcodes {
    private static final String MAIN = "com/maniacgamemod/ManiacGameMod";
    private static final String MAIN_CLASS = MAIN + ".class";
    private static final String GAME_STATE = "com/maniacgamemod/GameState";
    private static final String ROUND_SERVICE = "com/maniacgamemod/RoundService";
    private static final String LOOT_SERVICE = "com/maniacgamemod/LootService";
    private static final String NETWORK_HANDLER = "com/maniacgamemod/NetworkHandler";
    private static final String ERROR_LOGGER = "com/maniacgamemod/ManiacErrorLogger";
    private static final String BASE_VERSION = "1.0.153";
    private static final String NEW_VERSION = "1.0.154";
    private static final String BASE_SHA = "c2b9e77619494b981a5efed86d7582d9f8fe3ccb8f1ae5ac191ecf888d66fe85";

    private static final Set<String> ROUND_METHODS = Set.of(
        "roundDurationTicks", "startPreRound", "tickPreRound", "clearPreRoundEffects",
        "allPlayersReady", "syncReadyStateAll", "syncCountdown",
        "startSurvivorVictory", "startManiacVictory", "tickManiacVictory",
        "tickSurvivorVictory", "endRoundAfterSurvivorVictory",
        "startSurvivorDefeatCutscene", "tickSurvivorDefeatCutscene",
        "endRound", "beginRoleRoulette", "tickRoleRoulette"
    );

    // This service owns only neutral round resources (medical supplies and generator batteries).
    // Combat-equipment loot tables and their spawn/ability logic remain in ManiacGameMod unchanged.
    private static final Set<String> LOOT_METHODS = Set.of(
        "getGeneratorBatteryItem", "isManagedGeneratorBattery",
        "clearStaleGeneratorBatteries", "batteryGeneratorIndex",
        "isBatteryPositionForGenerator", "spawnGeneratorBatteries",
        "spawnGeneratorBatteryFrame", "isGeneratorBatteryPointAllowed",
        "isAnyGeneratorBatteryPoint", "spawnAssignedMedkits",
        "placeMedkitsInRandomZones", "isMedicalLoot", "buildLootZones",
        "filterLootPoints", "pickRandomLootPoint", "pickRandomBasementLootPoint",
        "isLootPointPhysicallyValid"
    );

    private static final Set<String> MUTABLE_FINAL_STATE = Set.of(
        "PRE_ROUND_MANIACS", "PRE_ROUND_LOCK_POS", "HOSTS", "READY_PLAYERS",
        "MANIAC_ABILITY_COOLDOWN", "MANIAC_ABILITY_USES", "MANIAC_ABILITY_ACTIVE",
        "ROUND_MANIAC_TYPES", "MANIAC_STUN_UNTIL_TICK", "MANIAC_STUN_IMMUNE_UNTIL_TICK",
        "MANIAC_STUN_POSITION", "SURVIVOR_NEXT_STUN_HIT_TICK", "MANIAC_DAMAGE_INDICATORS",
        "ORIGINAL_MPM_DATA", "ROUND_TRAP_POSITIONS", "MANIAC_NEXT_ATTACK_TICK",
        "MANUAL_MANIACS", "MANUAL_SURVIVORS", "ESCAPED_SURVIVORS", "KILLED_BY_MANIAC",
        "SURVIVOR_TAB_NUMBERS", "TAB_LAST_LIFE_UNITS", "ELIMINATED_SURVIVORS",
        "ROUND_SPAWN_ASSIGNMENTS", "ROUND_MANIAC_SPAWN_ASSIGNMENTS"
    );

    private ManiacJarPatcher154() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("base-1.0.153.jar output-1.0.154.jar");
        }
        Path input = Path.of(args[0]);
        Path output = Path.of(args[1]);
        String inputSha = sha256(Files.readAllBytes(input));
        if (!BASE_SHA.equals(inputSha)) {
            throw new IllegalStateException("Unexpected base JAR SHA-256: " + inputSha);
        }

        Map<String, byte[]> entries = readJar(input);
        Map<String, ClassNode> classes = readClasses(entries);
        ClassNode main = requireClass(classes, MAIN);
        Map<String, FieldNode> movedFields = collectStateFields(main);

        ClassNode gameState = createGameState(main, movedFields);
        addEnsureInitialized(main);

        ClassNode roundService = moveMethods(main, ROUND_SERVICE, ROUND_METHODS);
        ClassNode lootService = moveMethods(main, LOOT_SERVICE, LOOT_METHODS);
        ClassNode networkHandler = extractNetworkRegistration(main);

        injectEmptyCatchLogging(main);
        makeNestedDataTypesAccessible(classes, main);

        classes.put(GAME_STATE, gameState);
        classes.put(ROUND_SERVICE, roundService);
        classes.put(LOOT_SERVICE, lootService);
        classes.put(NETWORK_HANDLER, networkHandler);
        classes.put(ERROR_LOGGER, createErrorLogger(main));
        injectOtherEmptyCatchLogging(classes);

        rewriteStateReferences(classes, movedFields);
        exposeHelperDependencies(classes, List.of(roundService, lootService, networkHandler));

        String metadata = new String(entries.get("META-INF/mods.toml"), StandardCharsets.UTF_8);
        if (!metadata.contains("version=\"" + BASE_VERSION + "\"")) {
            throw new IllegalStateException("Expected MANIAC " + BASE_VERSION + " metadata.");
        }
        String updated = metadata.replace("version=\"" + BASE_VERSION + "\"",
                                          "version=\"" + NEW_VERSION + "\"");
        if (updated.equals(metadata) || count(updated, "version=\"" + NEW_VERSION + "\"") != 1) {
            throw new IllegalStateException("Could not update Forge mod metadata to " + NEW_VERSION);
        }
        entries.put("META-INF/mods.toml", updated.getBytes(StandardCharsets.UTF_8));

        for (Map.Entry<String, ClassNode> entry : classes.entrySet()) {
            String path = entry.getKey() + ".class";
            entries.put(path, writeClass(entry.getValue()));
        }

        writeJar(entries, output);
        verifyOutput(output, movedFields.size(), roundService, lootService, networkHandler, main);
        System.out.println("PASS: " + movedFields.size() + " mutable state fields are now owned by GameState.");
        System.out.println("PASS: round lifecycle methods were moved to RoundService with compatibility wrappers.");
        System.out.println("PASS: medical-supply and generator-battery routines were moved to LootService.");
        System.out.println("PASS: packet registration and packet ID counter were moved to NetworkHandler.");
        System.out.println("PASS: six empty core catch handlers now write contextual log entries.");
        System.out.println("PASS: MANIAC metadata updated to " + NEW_VERSION + "; JAR integrity verified.");
    }

    private static Map<String, byte[]> readJar(Path input) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(input.toFile())) {
            Enumeration<JarEntry> it = jar.entries();
            while (it.hasMoreElements()) {
                JarEntry entry = it.nextElement();
                if (isSignature(entry.getName())) continue;
                try (var stream = jar.getInputStream(entry)) {
                    entries.put(entry.getName(), stream.readAllBytes());
                }
            }
        }
        return entries;
    }

    private static Map<String, ClassNode> readClasses(Map<String, byte[]> entries) {
        Map<String, ClassNode> result = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            if (!entry.getKey().endsWith(".class")) continue;
            ClassNode node = new ClassNode(ASM9);
            new ClassReader(entry.getValue()).accept(node, ClassReader.EXPAND_FRAMES);
            result.put(node.name, node);
        }
        return result;
    }

    private static ClassNode requireClass(Map<String, ClassNode> classes, String name) {
        ClassNode node = classes.get(name);
        if (node == null) throw new IllegalStateException("Missing class " + name);
        return node;
    }

    private static Map<String, FieldNode> collectStateFields(ClassNode main) {
        Map<String, FieldNode> result = new LinkedHashMap<>();
        for (FieldNode field : main.fields) {
            if ((field.access & ACC_STATIC) == 0 || "nextPacketId".equals(field.name)) continue;
            boolean mutableReference = MUTABLE_FINAL_STATE.contains(field.name);
            if ((field.access & ACC_FINAL) == 0 || mutableReference) {
                result.put(key(field.name, field.desc), field);
            }
        }
        if (result.size() < 35) {
            throw new IllegalStateException("Unexpectedly few GameState fields selected: " + result.size());
        }
        return result;
    }

    private static ClassNode createGameState(ClassNode main, Map<String, FieldNode> fields) {
        ClassNode state = new ClassNode(ASM9);
        state.version = main.version;
        state.access = ACC_PUBLIC | ACC_FINAL | ACC_SUPER;
        state.name = GAME_STATE;
        state.superName = "java/lang/Object";
        state.sourceFile = "GameState.java";
        for (FieldNode source : fields.values()) {
            int access = (source.access | ACC_PUBLIC | ACC_STATIC) & ~(ACC_PRIVATE | ACC_PROTECTED | ACC_FINAL);
            FieldNode target = new FieldNode(ASM9, access, source.name, source.desc, source.signature, null);
            state.fields.add(target);
        }

        MethodNode clinit = new MethodNode(ASM9, ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.instructions.add(new MethodInsnNode(INVOKESTATIC, MAIN, "ensureStateInitialized", "()V", false));
        clinit.instructions.add(new InsnNode(RETURN));
        clinit.maxStack = 0;
        clinit.maxLocals = 0;
        state.methods.add(clinit);

        MethodNode ctor = new MethodNode(ASM9, ACC_PRIVATE, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        ctor.maxStack = 1;
        ctor.maxLocals = 1;
        state.methods.add(ctor);
        return state;
    }

    private static void addEnsureInitialized(ClassNode main) {
        for (MethodNode method : main.methods) {
            if ("ensureStateInitialized".equals(method.name) && "()V".equals(method.desc)) return;
        }
        MethodNode method = new MethodNode(ASM9, ACC_STATIC, "ensureStateInitialized", "()V", null, null);
        method.instructions.add(new InsnNode(RETURN));
        method.maxStack = 0;
        method.maxLocals = 0;
        main.methods.add(method);
    }

    private static ClassNode moveMethods(ClassNode main, String helperName, Set<String> names) {
        ClassNode helper = newHelper(helperName);
        List<MethodNode> selected = new ArrayList<>();
        for (MethodNode method : new ArrayList<>(main.methods)) {
            if (names.contains(method.name) && (method.access & ACC_STATIC) != 0) {
                selected.add(method);
            }
        }
        if (selected.isEmpty()) throw new IllegalStateException("No methods selected for " + helperName);

        Set<String> moved = new HashSet<>();
        for (MethodNode method : selected) moved.add(key(method.name, method.desc));

        for (MethodNode original : selected) {
            MethodNode copy = cloneMethod(original);
            copy.access = (copy.access | ACC_PUBLIC) & ~(ACC_PRIVATE | ACC_PROTECTED);
            rewriteMovedCalls(copy, helperName, moved);
            helper.methods.add(copy);
            replaceWithDelegate(original, helperName);
        }
        return helper;
    }

    private static MethodNode cloneMethod(MethodNode source) {
        String[] exceptions = source.exceptions == null ? null : source.exceptions.toArray(new String[0]);
        MethodNode target = new MethodNode(ASM9, source.access, source.name, source.desc,
                                           source.signature, exceptions);
        source.accept(target);
        return target;
    }

    private static void replaceWithDelegate(MethodNode method, String helperName) {
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        method.localVariables = null;
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;

        Type[] args = Type.getArgumentTypes(method.desc);
        int local = 0;
        int slots = 0;
        for (Type arg : args) {
            method.instructions.add(new VarInsnNode(arg.getOpcode(ILOAD), local));
            local += arg.getSize();
            slots += arg.getSize();
        }
        method.instructions.add(new MethodInsnNode(INVOKESTATIC, helperName, method.name, method.desc, false));
        Type result = Type.getReturnType(method.desc);
        method.instructions.add(new InsnNode(result.getSort() == Type.VOID ? RETURN : result.getOpcode(IRETURN)));
        method.maxStack = Math.max(2, slots + 1);
        method.maxLocals = slots;
    }

    private static void rewriteMovedCalls(MethodNode method, String helperName, Set<String> moved) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && MAIN.equals(call.owner)
                    && moved.contains(key(call.name, call.desc))) {
                call.owner = helperName;
            } else if (insn instanceof InvokeDynamicInsnNode indy) {
                indy.bsm = rewriteMethodHandle(indy.bsm, helperName, moved);
                for (int i = 0; i < indy.bsmArgs.length; i++) {
                    indy.bsmArgs[i] = rewriteConstant(indy.bsmArgs[i], helperName, moved);
                }
            } else if (insn instanceof LdcInsnNode ldc) {
                ldc.cst = rewriteConstant(ldc.cst, helperName, moved);
            }
        }
    }

    private static Object rewriteConstant(Object value, String helperName, Set<String> moved) {
        if (value instanceof Handle handle) return rewriteMethodHandle(handle, helperName, moved);
        if (value instanceof ConstantDynamic dynamic) {
            Object[] args = new Object[dynamic.getBootstrapMethodArgumentCount()];
            for (int i = 0; i < args.length; i++) {
                args[i] = rewriteConstant(dynamic.getBootstrapMethodArgument(i), helperName, moved);
            }
            return new ConstantDynamic(dynamic.getName(), dynamic.getDescriptor(),
                    rewriteMethodHandle(dynamic.getBootstrapMethod(), helperName, moved), args);
        }
        return value;
    }

    private static Handle rewriteMethodHandle(Handle handle, String helperName, Set<String> moved) {
        if (MAIN.equals(handle.getOwner()) && moved.contains(key(handle.getName(), handle.getDesc()))) {
            return new Handle(handle.getTag(), helperName, handle.getName(), handle.getDesc(), handle.isInterface());
        }
        return handle;
    }

    private static ClassNode extractNetworkRegistration(ClassNode main) {
        MethodNode constructor = null;
        for (MethodNode method : main.methods) {
            if ("<init>".equals(method.name) && "()V".equals(method.desc)) constructor = method;
        }
        if (constructor == null) throw new IllegalStateException("Missing ManiacGameMod constructor.");

        AbstractInsnNode firstRegister = null;
        for (AbstractInsnNode insn = constructor.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && "net/minecraftforge/network/simple/SimpleChannel".equals(call.owner)
                    && "registerMessage".equals(call.name)) {
                firstRegister = insn;
                break;
            }
        }
        if (firstRegister == null) throw new IllegalStateException("Could not locate packet registration.");

        AbstractInsnNode start = null;
        for (AbstractInsnNode insn = firstRegister.getPrevious(); insn != null; insn = insn.getPrevious()) {
            if (insn instanceof FieldInsnNode field && field.getOpcode() == GETSTATIC
                    && MAIN.equals(field.owner) && "NETWORK".equals(field.name)) {
                start = field;
            }
        }
        if (start == null) throw new IllegalStateException("Could not locate first network channel read.");

        AbstractInsnNode socialRegister = null;
        for (AbstractInsnNode insn = firstRegister; insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && "com/maniacgamemod/social/ManiacSocialServerPackets".equals(call.owner)
                    && "register".equals(call.name)) {
                socialRegister = call;
            }
        }
        if (socialRegister == null) throw new IllegalStateException("Could not locate social packet registration.");

        AbstractInsnNode end = null;
        for (AbstractInsnNode insn = socialRegister.getNext(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field && field.getOpcode() == PUTSTATIC
                    && MAIN.equals(field.owner) && "nextPacketId".equals(field.name)) {
                end = insn;
                break;
            }
        }
        if (end == null) throw new IllegalStateException("Could not locate final packet ID assignment.");

        ClassNode helper = newHelper(NETWORK_HANDLER);
        helper.fields.add(new FieldNode(ASM9, ACC_PRIVATE | ACC_STATIC, "nextPacketId", "I", null, null));
        MethodNode register = new MethodNode(ASM9, ACC_PUBLIC | ACC_STATIC, "registerMessages", "()V", null, null);
        Map<LabelNode, LabelNode> labels = new IdentityHashMap<>();
        for (AbstractInsnNode insn = start; insn != end.getNext(); insn = insn.getNext()) {
            if (insn instanceof LabelNode label) labels.put(label, new LabelNode());
        }
        for (AbstractInsnNode insn = start; insn != end.getNext(); insn = insn.getNext()) {
            AbstractInsnNode copy = insn.clone(labels);
            if (copy instanceof FieldInsnNode field
                    && MAIN.equals(field.owner) && "nextPacketId".equals(field.name)) {
                field.owner = NETWORK_HANDLER;
            }
            register.instructions.add(copy);
        }
        register.maxStack = Math.max(24, constructor.maxStack);
        register.maxLocals = 0;
        helper.methods.add(register);

        InsnList replacement = new InsnList();
        replacement.add(new MethodInsnNode(INVOKESTATIC, NETWORK_HANDLER, "registerMessages", "()V", false));
        AbstractInsnNode before = start;
        AbstractInsnNode cursor = start;
        while (cursor != end) {
            AbstractInsnNode next = cursor.getNext();
            constructor.instructions.remove(cursor);
            cursor = next;
        }
        constructor.instructions.insertBefore(end, replacement);
        constructor.instructions.remove(end);
        return helper;
    }

    private static ClassNode newHelper(String name) {
        ClassNode helper = new ClassNode(ASM9);
        helper.version = V17;
        helper.access = ACC_PUBLIC | ACC_FINAL | ACC_SUPER;
        helper.name = name;
        helper.superName = "java/lang/Object";
        helper.sourceFile = name.substring(name.lastIndexOf('/') + 1) + ".java";
        MethodNode ctor = new MethodNode(ASM9, ACC_PRIVATE, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        ctor.maxStack = 1;
        ctor.maxLocals = 1;
        helper.methods.add(ctor);
        return helper;
    }

    private static ClassNode createErrorLogger(ClassNode main) {
        ClassNode logger = newHelper(ERROR_LOGGER);
        MethodNode log = new MethodNode(ASM9, ACC_PUBLIC | ACC_STATIC, "log",
                "(Ljava/lang/Throwable;Ljava/lang/String;)V", null, null);
        log.instructions.add(new org.objectweb.asm.tree.FieldInsnNode(GETSTATIC, MAIN, "LOGGER", "Lorg/slf4j/Logger;"));
        log.instructions.add(new LdcInsnNode("MANIAC: exception suppressed in "));
        log.instructions.add(new VarInsnNode(ALOAD, 1));
        log.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/String", "concat",
                "(Ljava/lang/String;)Ljava/lang/String;", false));
        log.instructions.add(new VarInsnNode(ALOAD, 0));
        log.instructions.add(new MethodInsnNode(INVOKEINTERFACE, "org/slf4j/Logger", "warn",
                "(Ljava/lang/String;Ljava/lang/Throwable;)V", true));
        log.instructions.add(new InsnNode(RETURN));
        log.maxStack = 3;
        log.maxLocals = 2;
        logger.methods.add(log);

        MethodNode logSuppressed = new MethodNode(ASM9, ACC_PUBLIC | ACC_STATIC, "logSuppressed",
                "(Ljava/lang/Throwable;Ljava/lang/String;)V", null, null);
        logSuppressed.instructions.add(new org.objectweb.asm.tree.FieldInsnNode(GETSTATIC, MAIN, "LOGGER", "Lorg/slf4j/Logger;"));
        logSuppressed.instructions.add(new LdcInsnNode("MANIAC: optional/fallback exception in "));
        logSuppressed.instructions.add(new VarInsnNode(ALOAD, 1));
        logSuppressed.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/String", "concat",
                "(Ljava/lang/String;)Ljava/lang/String;", false));
        logSuppressed.instructions.add(new VarInsnNode(ALOAD, 0));
        logSuppressed.instructions.add(new MethodInsnNode(INVOKEINTERFACE, "org/slf4j/Logger", "debug",
                "(Ljava/lang/String;Ljava/lang/Throwable;)V", true));
        logSuppressed.instructions.add(new InsnNode(RETURN));
        logSuppressed.maxStack = 3;
        logSuppressed.maxLocals = 2;
        logger.methods.add(logSuppressed);
        return logger;
    }

    private static void injectEmptyCatchLogging(ClassNode main) {
        Map<String, List<String>> contexts = Map.of(
            "loadServerSettings", List.of("settings.invalid-host-uuid", "settings.load"),
            "saveOriginalManiacModel", List.of("mpm.save-original"),
            "restoreOriginalManiacModel", List.of("mpm.restore-original"),
            "applyMpmLocalTexture", List.of("mpm.apply-local-texture"),
            "applyMpmScale", List.of("mpm.apply-scale")
        );

        int total = 0;
        for (MethodNode method : main.methods) {
            List<String> names = contexts.get(method.name);
            if (names == null) continue;

            Set<LabelNode> visitedHandlers = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            int contextIndex = 0;
            for (TryCatchBlockNode block : method.tryCatchBlocks) {
                if (!visitedHandlers.add(block.handler) || !isEmptyCatchHandler(block.handler, method)) {
                    continue;
                }
                if (contextIndex >= names.size()) {
                    throw new IllegalStateException("More empty catches than expected in " + method.name);
                }

                AbstractInsnNode insertion = firstExecutable(block.handler.getNext());
                if (insertion == null) {
                    throw new IllegalStateException("Empty catch handler has no executable instruction in " + method.name);
                }

                InsnList logging = new InsnList();
                logging.add(new InsnNode(DUP));
                logging.add(new LdcInsnNode(names.get(contextIndex++)));
                logging.add(new MethodInsnNode(INVOKESTATIC, ERROR_LOGGER, "log",
                        "(Ljava/lang/Throwable;Ljava/lang/String;)V", false));
                method.instructions.insertBefore(insertion, logging);
                method.maxStack = Math.max(method.maxStack, 4);
                total++;
            }

            if (contextIndex != names.size()) {
                throw new IllegalStateException("Expected " + names.size() + " empty catch handlers in "
                        + method.name + ", found " + contextIndex);
            }
        }
        if (total != 6) {
            throw new IllegalStateException("Expected six genuinely empty catches to be logged, injected " + total);
        }
    }

    private static void injectOtherEmptyCatchLogging(Map<String, ClassNode> classes) {
        Set<String> classesWithSourceEmptyCatches = Set.of(
            "com/maniacgamemod/ManiacClientApi",
            "com/maniacgamemod/social/ManiacSocialServerPackets",
            "com/maniacgamemod/client/ManiacSkinIntegration",
            "com/maniacgamemod/client/ManiacSettingsScreen",
            "com/maniacgamemod/client/ManiacVoiceClient",
            "com/maniacgamemod/client/ManiacSocialAudioDevices",
            "com/maniacgamemod/client/NewYearSnowOverlay",
            "com/maniacgamemod/client/SurvivorStaminaClientEvents",
            "com/maniacgamemod/client/ManualRoleOverlay",
            "com/maniacgamemod/client/ManiacSkinCatalogScreen",
            "com/maniacgamemod/client/ManiacUiBlurEvents",
            "com/maniacgamemod/client/ManiacCustomizationStudioScreen",
            "com/maniacgamemod/client/ManiacPreviewModelHooks",
            "com/maniacgamemod/client/NewYearSnowSettings",
            "com/maniacgamemod/client/ManiacClientSettings"
        );
        int total = 0;
        int sourceEmptyCandidates = 0;
        for (ClassNode owner : classes.values()) {
            if (!classesWithSourceEmptyCatches.contains(owner.name)) continue;
            for (MethodNode method : owner.methods) {
                Set<LabelNode> visitedHandlers = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                for (TryCatchBlockNode block : method.tryCatchBlocks) {
                    if (!visitedHandlers.add(block.handler)) continue;

                    // Do not infer whether the handler is empty from bytecode shape:
                    // javac can merge an empty catch with a normal-flow join or emit
                    // synthetic cleanup handlers for try-with-resources. A DEBUG
                    // breadcrumb at each unique handler preserves every original
                    // fallback/cleanup/rethrow path while making swallowed failures traceable.
                    if (isEmptyCatchHandler(block.handler, method)) {
                        sourceEmptyCandidates++;
                    }

                    AbstractInsnNode insertion = firstExecutable(block.handler.getNext());
                    if (insertion == null) continue;

                    String context = owner.name.replace('/', '.') + "#" + method.name + method.desc;
                    InsnList logging = new InsnList();
                    logging.add(new InsnNode(DUP));
                    logging.add(new LdcInsnNode(context));
                    logging.add(new MethodInsnNode(INVOKESTATIC, ERROR_LOGGER, "logSuppressed",
                            "(Ljava/lang/Throwable;Ljava/lang/String;)V", false));
                    method.instructions.insertBefore(insertion, logging);
                    method.maxStack = Math.max(method.maxStack, 4);
                    total++;
                }
            }
        }
        if (total < 50 || sourceEmptyCandidates < 20) {
            throw new IllegalStateException("Catch instrumentation unexpectedly small: instrumented "
                    + total + " handlers, empty-handler bytecode candidates " + sourceEmptyCandidates);
        }
        System.out.println("PASS: " + total + " additional catch handlers have DEBUG diagnostics.");
        System.out.println("INFO: " + sourceEmptyCandidates + " additional handlers matched the empty-handler bytecode heuristic.");
    }

    private static String describeHandler(LabelNode handler) {
        StringBuilder out = new StringBuilder();
        AbstractInsnNode current = firstExecutable(handler.getNext());
        int shown = 0;
        while (current != null && shown++ < 8) {
            out.append(current.getClass().getSimpleName()).append(':').append(current.getOpcode()).append(' ');
            current = firstExecutable(current.getNext());
        }
        return out.toString().trim();
    }

    private static AbstractInsnNode firstExecutable(AbstractInsnNode instruction) {
        AbstractInsnNode current = instruction;
        while (current != null && (current instanceof FrameNode
                || current instanceof LineNumberNode
                || current instanceof LabelNode)) {
            current = current.getNext();
        }
        return current;
    }

    private static boolean isEmptyCatchHandler(LabelNode handler, MethodNode method) {
        AbstractInsnNode first = firstExecutable(handler.getNext());
        if (first == null) return true;

        boolean storesOrDiscardsException =
                first instanceof VarInsnNode variable && variable.getOpcode() == ASTORE
                || first.getOpcode() == POP;
        if (!storesOrDiscardsException) return false;

        AbstractInsnNode next = firstExecutable(first.getNext());
        while (next != null && next.getOpcode() == NOP) {
            next = firstExecutable(next.getNext());
        }
        if (next == null) return true;

        int opcode = next.getOpcode();
        if (opcode == GOTO || opcode == RETURN || opcode == ATHROW) return true;

        // Empty source catches commonly fall through to the same continuation
        // as the successful try path. Only count a join label targeted from the
        // protected region belonging to this exact handler.
        for (AbstractInsnNode raw = first.getNext(); raw != null; raw = raw.getNext()) {
            if (raw instanceof FrameNode || raw instanceof LineNumberNode) continue;
            if (raw instanceof LabelNode label) {
                if (isNormalFlowJoinForHandler(method, handler, label)) return true;
                continue;
            }
            break;
        }
        return false;
    }

    private static boolean isNormalFlowJoinForHandler(MethodNode method, LabelNode handler,
                                                       LabelNode target) {
        for (TryCatchBlockNode block : method.tryCatchBlocks) {
            if (block.handler != handler) continue;
            boolean inProtectedRegion = false;
            for (AbstractInsnNode current = method.instructions.getFirst(); current != null;
                 current = current.getNext()) {
                if (current == block.start) inProtectedRegion = true;
                if (current == block.end) break;
                if (!inProtectedRegion) continue;

                if (current instanceof JumpInsnNode jump && jump.label == target) return true;
                if (current instanceof org.objectweb.asm.tree.TableSwitchInsnNode table
                        && (table.dflt == target || table.labels.contains(target))) return true;
                if (current instanceof org.objectweb.asm.tree.LookupSwitchInsnNode lookup
                        && (lookup.dflt == target || lookup.labels.contains(target))) return true;
            }
        }
        return false;
    }

    private static void makeNestedDataTypesAccessible(Map<String, ClassNode> classes, ClassNode main) {
        Set<String> targets = Set.of(MAIN + "$SpawnPoint", MAIN + "$LootPoint", MAIN + "$LootZone");
        for (ClassNode node : classes.values()) {
            if (node.innerClasses == null) continue;
            for (org.objectweb.asm.tree.InnerClassNode inner : node.innerClasses) {
                if (targets.contains(inner.name)) {
                    inner.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
                }
            }
        }
    }

    private static void rewriteStateReferences(Map<String, ClassNode> classes, Map<String, FieldNode> movedFields) {
        for (ClassNode owner : classes.values()) {
            for (MethodNode method : owner.methods) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn instanceof FieldInsnNode field && MAIN.equals(field.owner)
                            && movedFields.containsKey(key(field.name, field.desc))) {
                        FieldNode original = movedFields.get(key(field.name, field.desc));
                        if (field.getOpcode() == PUTSTATIC) {
                            boolean canMirror = (original.access & ACC_FINAL) == 0
                                    || (MAIN.equals(owner.name) && "<clinit>".equals(method.name));
                            if (canMirror) {
                                int dup = Type.getType(field.desc).getSize() == 2 ? DUP2 : DUP;
                                method.instructions.insertBefore(field, new InsnNode(dup));
                                field.owner = GAME_STATE;
                                method.instructions.insert(field,
                                        new FieldInsnNode(PUTSTATIC, MAIN, field.name, field.desc));
                            } else {
                                field.owner = GAME_STATE;
                            }
                        } else {
                            field.owner = GAME_STATE;
                        }
                    } else if (insn instanceof InvokeDynamicInsnNode indy) {
                        indy.bsm = rewriteFieldHandle(indy.bsm, movedFields);
                        for (int i = 0; i < indy.bsmArgs.length; i++) {
                            indy.bsmArgs[i] = rewriteFieldConstant(indy.bsmArgs[i], movedFields);
                        }
                    } else if (insn instanceof LdcInsnNode ldc) {
                        ldc.cst = rewriteFieldConstant(ldc.cst, movedFields);
                    }
                    insn = next;
                }
            }
        }
        ClassNode main = classes.get(MAIN);
        if (main != null) {
            for (FieldNode field : main.fields) {
                if (movedFields.containsKey(key(field.name, field.desc))) {
                    field.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
                }
            }
        }
    }

    private static Object rewriteFieldConstant(Object value, Map<String, FieldNode> movedFields) {
        if (value instanceof Handle handle) return rewriteFieldHandle(handle, movedFields);
        if (value instanceof ConstantDynamic dynamic) {
            Object[] args = new Object[dynamic.getBootstrapMethodArgumentCount()];
            for (int i = 0; i < args.length; i++) {
                args[i] = rewriteFieldConstant(dynamic.getBootstrapMethodArgument(i), movedFields);
            }
            return new ConstantDynamic(dynamic.getName(), dynamic.getDescriptor(),
                    rewriteFieldHandle(dynamic.getBootstrapMethod(), movedFields), args);
        }
        return value;
    }

    private static Handle rewriteFieldHandle(Handle handle, Map<String, FieldNode> movedFields) {
        if (MAIN.equals(handle.getOwner()) && movedFields.containsKey(key(handle.getName(), handle.getDesc()))) {
            return new Handle(handle.getTag(), GAME_STATE, handle.getName(), handle.getDesc(), handle.isInterface());
        }
        return handle;
    }

    private static void exposeHelperDependencies(Map<String, ClassNode> classes, List<ClassNode> helpers) {
        for (ClassNode helper : helpers) {
            for (MethodNode method : helper.methods) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof FieldInsnNode field) {
                        exposeField(classes, field.owner, field.name, field.desc);
                    } else if (insn instanceof MethodInsnNode call) {
                        exposeMethod(classes, call.owner, call.name, call.desc);
                    } else if (insn instanceof InvokeDynamicInsnNode indy) {
                        exposeHandle(classes, indy.bsm);
                        for (Object arg : indy.bsmArgs) exposeConstant(classes, arg);
                    } else if (insn instanceof LdcInsnNode ldc) {
                        exposeConstant(classes, ldc.cst);
                    }
                }
            }
        }
    }

    private static void exposeConstant(Map<String, ClassNode> classes, Object value) {
        if (value instanceof Handle handle) exposeHandle(classes, handle);
        else if (value instanceof ConstantDynamic dynamic) {
            exposeHandle(classes, dynamic.getBootstrapMethod());
            for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                exposeConstant(classes, dynamic.getBootstrapMethodArgument(i));
            }
        }
    }

    private static void exposeHandle(Map<String, ClassNode> classes, Handle handle) {
        if (handle.getTag() >= H_GETFIELD && handle.getTag() <= H_PUTSTATIC) {
            exposeField(classes, handle.getOwner(), handle.getName(), handle.getDesc());
        } else if (handle.getTag() >= H_INVOKEVIRTUAL && handle.getTag() <= H_INVOKEINTERFACE) {
            exposeMethod(classes, handle.getOwner(), handle.getName(), handle.getDesc());
        }
    }

    private static void exposeField(Map<String, ClassNode> classes, String owner, String name, String desc) {
        ClassNode node = classes.get(owner);
        if (node == null) return;
        for (FieldNode field : node.fields) {
            if (field.name.equals(name) && field.desc.equals(desc)) {
                field.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
            }
        }
    }

    private static void exposeMethod(Map<String, ClassNode> classes, String owner, String name, String desc) {
        ClassNode node = classes.get(owner);
        if (node == null) return;
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(desc)) {
                method.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
            }
        }
    }

    private static String key(String name, String desc) {
        return name + desc;
    }

    private static boolean isSignature(String name) {
        if (!name.startsWith("META-INF/")) return false;
        String upper = name.toUpperCase(java.util.Locale.ROOT);
        return upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC");
    }

    private static int count(String text, String needle) {
        int total = 0;
        int position = 0;
        while ((position = text.indexOf(needle, position)) >= 0) {
            total++;
            position += needle.length();
        }
        return total;
    }

    private static String sha256(byte[] bytes) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder out = new StringBuilder();
        for (byte b : hash) out.append(String.format("%02x", b));
        return out.toString();
    }

    private static void writeJar(Map<String, byte[]> entries, Path output) throws IOException {
        Path parent = output.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
    }

    private static byte[] writeClass(ClassNode node) {
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static void verifyOutput(Path output, int stateFields, ClassNode roundService,
                                     ClassNode lootService, ClassNode networkHandler,
                                     ClassNode main) throws Exception {
        if (!Files.isRegularFile(output) || Files.size(output) < 100_000) {
            throw new IllegalStateException("Output JAR missing or unexpectedly small.");
        }
        Map<String, byte[]> entries = readJar(output);
        if (!entries.containsKey(GAME_STATE + ".class")
                || !entries.containsKey(ROUND_SERVICE + ".class")
                || !entries.containsKey(LOOT_SERVICE + ".class")
                || !entries.containsKey(NETWORK_HANDLER + ".class")
                || !entries.containsKey(ERROR_LOGGER + ".class")) {
            throw new IllegalStateException("One or more service classes are missing from the output.");
        }
        if (stateFields < 35) {
            throw new IllegalStateException("GameState field verification failed.");
        }
        if (roundService.methods.size() < 10 || lootService.methods.size() < 10) {
            throw new IllegalStateException("Service method extraction incomplete.");
        }
        boolean registrationCall = false;
        for (MethodNode method : main.methods) {
            if (!"<init>".equals(method.name)) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call
                        && NETWORK_HANDLER.equals(call.owner) && "registerMessages".equals(call.name)) {
                    registrationCall = true;
                }
            }
        }
        if (!registrationCall) throw new IllegalStateException("Main constructor does not delegate to NetworkHandler.");
        String metadata = new String(entries.get("META-INF/mods.toml"), StandardCharsets.UTF_8);
        if (!metadata.contains("version=\"" + NEW_VERSION + "\"")) {
            throw new IllegalStateException("Output metadata version mismatch.");
        }
        try (JarFile jar = new JarFile(output.toFile())) {
            jar.stream().forEach(entry -> {
                try (var in = jar.getInputStream(entry)) {
                    in.readAllBytes();
                } catch (IOException error) {
                    throw new IllegalStateException("Unreadable JAR entry: " + entry.getName(), error);
                }
            });
        }
    }
}
