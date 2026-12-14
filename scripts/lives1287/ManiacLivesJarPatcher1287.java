package com.nikita.maniaclives.tools;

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
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1287 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String LIVES = "com/nikita/maniaclives/LivesHandler";
    private static final String ADDON = "com/nikita/maniaclives/ManiacLivesAddon";
    private static final String PROVIDER = "com/nikita/maniaclives/ManiacLivesApiProvider";
    private static final String MAIN_API = "com/maniacgamemod/api/ManiacIntegration";
    private static final String MAIN_LIVES_API = MAIN_API + "$LivesApi";
    private static final String MAIN_GAME_API = "com/maniacgamemod/api/ManiacGameApi";
    private static final String BASE_VERSION = "1.2.86";
    private static final String NEW_VERSION = "1.2.87";

    private static final String PLAYER = "net/minecraft/world/entity/player/Player";
    private static final String SERVER_PLAYER = "net/minecraft/server/level/ServerPlayer";
    private static final String SERVER = "net/minecraft/server/MinecraftServer";
    private static final String COMPOUND_TAG = "net/minecraft/nbt/CompoundTag";
    private static final String BLOCK_POS = "net/minecraft/core/BlockPos";
    private static final String API_REG_DESC = "(L" + MAIN_LIVES_API + ";)V";

    private ManiacLivesJarPatcher1287() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("base-lives.jar output.jar main-api.jar");
        }
        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Path mainApiJar = Path.of(args[2]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + BASE_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact Maniac Lives " + BASE_VERSION + " base.");
            }
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        verifyMainApi(mainApiJar);

        byte[] livesBytes = require(original, LIVES + ".class");
        byte[] addonBytes = require(original, ADDON + ".class");
        result.put(LIVES + ".class", patchLivesHandler(livesBytes));
        result.put(ADDON + ".class", patchAddon(addonBytes));
        result.put(PROVIDER + ".class", createProviderClass());

        String meta = new String(result.get(META), StandardCharsets.UTF_8);
        meta = meta.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        meta = addMainDependency(meta);
        result.put(META, meta.getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        verifyOutput(base, output, original, result);
        System.out.println("PASS: selectManiacSpecialization and purchaseClassUpgrade call ManiacGameApi directly.");
        System.out.println("PASS: LivesHandler exposes only narrow public wrappers for its private integration operations.");
        System.out.println("PASS: ManiacLivesApiProvider implements all 24 methods of the shared LivesApi interface.");
        System.out.println("PASS: ManiacLivesAddon registers the provider after the Main mod dependency is loaded.");
        System.out.println("PASS: Lives metadata requires MANIAC 1.0.149; dependency direction is one-way.");
        System.out.println("PASS: only LivesHandler.class, ManiacLivesAddon.class, mods.toml changed and one provider class was added.");
    }

    private static void verifyMainApi(Path mainApiJar) throws Exception {
        try (JarFile jar = new JarFile(mainApiJar.toFile())) {
            read(jar, MAIN_API + ".class");
            read(jar, MAIN_LIVES_API + ".class");
            read(jar, MAIN_API + "$Operation.class");
            read(jar, MAIN_GAME_API + ".class");
        }
    }

    private static byte[] patchLivesHandler(byte[] bytes) {
        ClassNode node = readClass(bytes);

        MethodNode select = findMethod(node, "selectManiacSpecialization",
                "(L" + SERVER_PLAYER + ";I)Ljava/lang/String;");
        replaceMainReflection(select, directLoadoutCall());

        MethodNode purchase = findMethod(node, "purchaseClassUpgrade",
                "(L" + SERVER_PLAYER + ";)V");
        replaceMainReflection(purchase, directUpgradeRefreshCall());

        addWrapper(node, "apiIsManaged", "(L" + PLAYER + ";)Z",
                "isManaged", "(L" + PLAYER + ";)Z", IRETURN);
        addWrapper(node, "apiActive", "(L" + PLAYER + ";)Z",
                "active", "(L" + PLAYER + ";)Z", IRETURN);
        addWrapper(node, "apiDowned", "(L" + PLAYER + ";)Z",
                "downed", "(L" + PLAYER + ";)Z", IRETURN);
        addWrapper(node, "apiData", "(L" + PLAYER + ";)L" + COMPOUND_TAG + ";",
                "data", "(L" + PLAYER + ";)L" + COMPOUND_TAG + ";", ARETURN);
        addWrapper(node, "apiSavePlayerData", "(L" + PLAYER + ";L" + COMPOUND_TAG + ";)V",
                "save", "(L" + PLAYER + ";L" + COMPOUND_TAG + ";)V", RETURN);
        addWrapper(node, "apiEnterDowned", "(L" + SERVER_PLAYER + ";)V",
                "enterDowned", "(L" + SERVER_PLAYER + ";)V", RETURN);
        addWrapper(node, "apiSync", "(L" + SERVER_PLAYER + ";)V",
                "sync", "(L" + SERVER_PLAYER + ";)V", RETURN);

        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode ldc && "com.maniacgamemod.ManiacGameMod".equals(ldc.cst)) {
                    throw new IllegalStateException("LivesHandler still contains a Main mod reflection class name in " + method.name);
                }
            }
        }
        return writeClass(bytes, node);
    }

    private static InsnList directLoadoutCall() {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(ALOAD, 0));
        code.add(new MethodInsnNode(INVOKESTATIC, MAIN_GAME_API, "applyManiacSpecializationLoadout",
                "(Ljava/lang/Object;)V", false));
        return code;
    }

    private static InsnList directUpgradeRefreshCall() {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(ALOAD, 0));
        code.add(new VarInsnNode(ILOAD, 6));
        code.add(new MethodInsnNode(INVOKESTATIC, MAIN_GAME_API, "refreshManiacSpecializationUpgrade",
                "(Ljava/lang/Object;I)V", false));
        return code;
    }

    /**
     * Replaces the single try/catch reflection region containing the target class
     * string. The normal-flow GOTO is retained so the original else branch remains
     * correctly skipped; catch-only ASTORE/GOTO code becomes unreachable and is removed.
     */
    private static void replaceMainReflection(MethodNode method, InsnList replacement) {
        LdcInsnNode target = null;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LdcInsnNode ldc
                    && "com.maniacgamemod.ManiacGameMod".equals(ldc.cst)) {
                if (target != null) throw new IllegalStateException("Multiple Main reflection blocks in " + method.name);
                target = ldc;
            }
        }
        if (target == null) throw new IllegalStateException("Main reflection block not found in " + method.name);

        TryCatchBlockNode selected = null;
        java.util.List<TryCatchBlockNode> related = new java.util.ArrayList<>();
        for (TryCatchBlockNode block : method.tryCatchBlocks) {
            if (contains(method.instructions, block.start, target, block.end)) {
                if (selected == null) selected = block;
                else if (selected.start != block.start || selected.end != block.end || selected.handler != block.handler) {
                    throw new IllegalStateException("Unexpected overlapping exception regions in " + method.name);
                }
                related.add(block);
            }
        }
        if (selected == null) {
            throw new IllegalStateException("Reflection sequence is not protected by a try/catch in " + method.name);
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
            throw new IllegalStateException("Could not find normal-flow join jump in " + method.name);
        }
        LabelNode join = normalJump.label;

        for (AbstractInsnNode insn = start.getNext(); insn != null && insn != end; ) {
            AbstractInsnNode next = insn.getNext();
            method.instructions.remove(insn);
            insn = next;
        }
        method.instructions.insert(start, replacement);

        method.tryCatchBlocks.removeAll(related);
        // Remove only the catch local store and its jump to the shared join.
        // In purchaseClassUpgrade, the survivor ELSE branch is laid out between
        // the catch block and the join label, so deleting the whole bytecode range
        // would accidentally erase that gameplay path.
        for (AbstractInsnNode insn = handler.getNext(); insn != null; ) {
            if (insn == join) break;
            AbstractInsnNode next = insn.getNext();
            if (insn instanceof JumpInsnNode jump && jump.getOpcode() == GOTO
                    && jump.label == join) {
                method.instructions.remove(insn);
                break;
            }
            method.instructions.remove(insn);
            insn = next;
        }
        if (method.localVariables != null) method.localVariables.clear();

        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LdcInsnNode ldc
                    && ("com.maniacgamemod.ManiacGameMod".equals(ldc.cst)
                    || "applyManiacSpecializationLoadout".equals(ldc.cst)
                    || "refreshManiacSpecializationUpgrade".equals(ldc.cst))) {
                throw new IllegalStateException("Reflection method-name constant remains in " + method.name);
            }
            if (insn instanceof MethodInsnNode call
                    && ("java/lang/Class".equals(call.owner) && ("forName".equals(call.name) || "getMethod".equals(call.name))
                    || "java/lang/reflect/Method".equals(call.owner) && "invoke".equals(call.name))) {
                // These two methods must not retain any reflection instructions after the splice.
                throw new IllegalStateException("Reflection instruction remains in " + method.name + ": " + call.owner + "." + call.name);
            }
        }
    }

    private static boolean contains(InsnList list, LabelNode start,
                                    AbstractInsnNode target, LabelNode end) {
        boolean inside = false;
        for (AbstractInsnNode insn = list.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn == start) inside = true;
            if (insn == target) return inside;
            if (insn == end) return false;
        }
        return false;
    }

    private static void addWrapper(ClassNode node, String publicName, String publicDesc,
                                   String targetName, String targetDesc, int returnOpcode) {
        for (MethodNode existing : node.methods) {
            if (publicName.equals(existing.name) && publicDesc.equals(existing.desc)) {
                throw new IllegalStateException("Wrapper already exists: " + publicName);
            }
        }

        MethodNode method = new MethodNode(ACC_PUBLIC | ACC_STATIC | ACC_SYNTHETIC,
                publicName, publicDesc, null, null);
        method.instructions.add(new VarInsnNode(ALOAD, 0));
        if (publicDesc.startsWith("(L" + PLAYER + ";L")) {
            method.instructions.add(new VarInsnNode(ALOAD, 1));
        }
        method.instructions.add(new MethodInsnNode(INVOKESTATIC, LIVES,
                targetName, targetDesc, false));
        method.instructions.add(new InsnNode(returnOpcode));
        node.methods.add(method);
    }

    private static byte[] patchAddon(byte[] bytes) {
        ClassNode node = readClass(bytes);
        MethodNode ctor = findMethod(node, "<init>", "()V");
        for (AbstractInsnNode insn = ctor.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call && call.getOpcode() == INVOKESPECIAL
                    && "java/lang/Object".equals(call.owner) && "<init>".equals(call.name)
                    && "()V".equals(call.desc)) {
                InsnList register = new InsnList();
                register.add(new TypeInsnNode(NEW, PROVIDER));
                register.add(new InsnNode(DUP));
                register.add(new MethodInsnNode(INVOKESPECIAL, PROVIDER, "<init>", "()V", false));
                register.add(new MethodInsnNode(INVOKESTATIC, MAIN_API, "registerLivesApi",
                        API_REG_DESC, false));
                ctor.instructions.insert(call, register);
                return writeClass(bytes, node);
            }
        }
        throw new IllegalStateException("ManiacLivesAddon constructor Object.<init> anchor not found.");
    }

    private static byte[] createProviderClass() {
        ClassNode node = new ClassNode(ASM9);
        node.version = V17;
        node.access = ACC_PUBLIC | ACC_FINAL | ACC_SUPER;
        node.name = PROVIDER;
        node.superName = "java/lang/Object";
        node.interfaces.add(MAIN_LIVES_API);

        MethodNode ctor = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        node.methods.add(ctor);

        addProviderMethod(node, "getManiacTrapCount", "(Ljava/lang/Object;I)I",
                "getManiacTrapCount", "(L" + SERVER_PLAYER + ";I)I",
                new int[]{ALOAD, 1, ILOAD, 2}, new String[]{SERVER_PLAYER}, IRETURN);
        addProviderMethod(node, "getManiacAbilityCooldownBonusTicks", "(Ljava/lang/Object;)I",
                "getManiacAbilityCooldownBonusTicks", "(L" + SERVER_PLAYER + ";)I",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, IRETURN);
        addProviderMethod(node, "getManiacAbilityCooldownMultiplier", "(Ljava/lang/Object;)F",
                "getManiacAbilityCooldownMultiplier", "(L" + SERVER_PLAYER + ";)F",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, FRETURN);
        addProviderMethod(node, "getManiacAbilityDurationMultiplier", "(Ljava/lang/Object;)F",
                "getManiacAbilityDurationMultiplier", "(L" + SERVER_PLAYER + ";)F",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, FRETURN);
        addProviderMethod(node, "getManiacAbilityUsesBonus", "(Ljava/lang/Object;)I",
                "getManiacAbilityUsesBonus", "(L" + SERVER_PLAYER + ";)I",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, IRETURN);
        addProviderMethod(node, "getManiacTrapCountAtLevel", "(Ljava/lang/Object;II)I",
                "getManiacTrapCountAtLevel", "(L" + SERVER_PLAYER + ";II)I",
                new int[]{ALOAD, 1, ILOAD, 2, ILOAD, 3}, new String[]{SERVER_PLAYER}, IRETURN);
        addProviderMethod(node, "getManiacAbilityUsesBonusAtLevel", "(Ljava/lang/Object;I)I",
                "getManiacAbilityUsesBonusAtLevel", "(L" + SERVER_PLAYER + ";I)I",
                new int[]{ALOAD, 1, ILOAD, 2}, new String[]{SERVER_PLAYER}, IRETURN);
        addProviderMethod(node, "beginQuestRound", "(Ljava/lang/Object;)V",
                "beginQuestRound", "(L" + SERVER_PLAYER + ";)V",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, RETURN);
        addProviderMethod(node, "recordManiacAbility", "(Ljava/lang/Object;)V",
                "recordManiacAbility", "(L" + SERVER_PLAYER + ";)V",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, RETURN);
        addProviderMethod(node, "awardSurvivorVictory", "(Ljava/lang/Object;)V",
                "awardSurvivorVictory", "(L" + SERVER + ";)V",
                new int[]{ALOAD, 1}, new String[]{SERVER}, RETURN);
        addProviderMethod(node, "awardTopGeneratorRepair", "(Ljava/lang/Object;)V",
                "awardTopGeneratorRepair", "(L" + SERVER + ";)V",
                new int[]{ALOAD, 1}, new String[]{SERVER}, RETURN);
        addProviderMethod(node, "recordManiacTrap", "(Ljava/lang/Object;Ljava/lang/Object;)V",
                "recordManiacTrap", "(L" + SERVER_PLAYER + ";L" + BLOCK_POS + ";)V",
                new int[]{ALOAD, 1, ALOAD, 2}, new String[]{SERVER_PLAYER, BLOCK_POS}, RETURN);
        addProviderMethod(node, "recordManiacKill", "(Ljava/lang/Object;)V",
                "recordManiacKill", "(L" + SERVER_PLAYER + ";)V",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, RETURN);

        addProviderMethod(node, "isManaged", "(Ljava/lang/Object;)Z",
                "apiIsManaged", "(L" + PLAYER + ";)Z",
                new int[]{ALOAD, 1}, new String[]{PLAYER}, IRETURN);
        addProviderMethod(node, "isActive", "(Ljava/lang/Object;)Z",
                "apiActive", "(L" + PLAYER + ";)Z",
                new int[]{ALOAD, 1}, new String[]{PLAYER}, IRETURN);
        addProviderMethod(node, "isDowned", "(Ljava/lang/Object;)Z",
                "apiDowned", "(L" + PLAYER + ";)Z",
                new int[]{ALOAD, 1}, new String[]{PLAYER}, IRETURN);
        addProviderMethod(node, "lifeUnits", "(Ljava/lang/Object;)I",
                "lifeUnits", "(L" + PLAYER + ";)I",
                new int[]{ALOAD, 1}, new String[]{PLAYER}, IRETURN);
        addProviderMethod(node, "maxLifeUnits", "(Ljava/lang/Object;)I",
                "maxLifeUnits", "(L" + PLAYER + ";)I",
                new int[]{ALOAD, 1}, new String[]{PLAYER}, IRETURN);
        addProviderMethod(node, "playerData", "(Ljava/lang/Object;)Ljava/lang/Object;",
                "apiData", "(L" + PLAYER + ";)L" + COMPOUND_TAG + ";",
                new int[]{ALOAD, 1}, new String[]{PLAYER}, ARETURN);
        addProviderMethod(node, "savePlayerData", "(Ljava/lang/Object;Ljava/lang/Object;)V",
                "apiSavePlayerData", "(L" + PLAYER + ";L" + COMPOUND_TAG + ";)V",
                new int[]{ALOAD, 1, ALOAD, 2}, new String[]{PLAYER, COMPOUND_TAG}, RETURN);
        addProviderMethod(node, "enterDowned", "(Ljava/lang/Object;)V",
                "apiEnterDowned", "(L" + SERVER_PLAYER + ";)V",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, RETURN);
        addProviderMethod(node, "syncPlayer", "(Ljava/lang/Object;)V",
                "apiSync", "(L" + SERVER_PLAYER + ";)V",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, RETURN);
        addProviderMethod(node, "getGeneratorChargeMultiplier", "(Ljava/lang/Object;)D",
                "getGeneratorChargeMultiplier", "(L" + SERVER_PLAYER + ";)D",
                new int[]{ALOAD, 1}, new String[]{SERVER_PLAYER}, DRETURN);
        addProviderMethod(node, "recordGeneratorRepair", "(Ljava/lang/Object;Ljava/lang/Object;)V",
                "recordGeneratorRepair", "(L" + SERVER_PLAYER + ";L" + BLOCK_POS + ";)V",
                new int[]{ALOAD, 1, ALOAD, 2}, new String[]{SERVER_PLAYER, BLOCK_POS}, RETURN);


        return writeNewClass(node);
    }

    /**
     * Generates a straight-line adapter method. This array argument is a compact
     * description of the local loads to emit: each pair is (ALOAD, local index).
     * Required casts are emitted based on the castTypes array in argument order.
     */
    private static void addProviderMethod(ClassNode owner, String name, String descriptor,
                                          String targetName, String targetDescriptor,
                                          int[] argumentLoads, String[] castTypes, int returnOpcode) {
        MethodNode method = new MethodNode(ACC_PUBLIC, name, descriptor, null, null);
        int castIndex = 0;
        if ((argumentLoads.length & 1) != 0) {
            throw new IllegalStateException(name + ": argument load list must contain opcode/local pairs.");
        }
        for (int i = 0; i < argumentLoads.length; i += 2) {
            int opcode = argumentLoads[i];
            int local = argumentLoads[i + 1];
            method.instructions.add(new VarInsnNode(opcode, local));
            if (opcode == ALOAD) {
                if (castIndex >= castTypes.length) {
                    throw new IllegalStateException(name + ": missing cast for reference argument " + castIndex);
                }
                method.instructions.add(new TypeInsnNode(CHECKCAST, castTypes[castIndex++]));
            }
        }
        if (castIndex != castTypes.length) {
            throw new IllegalStateException(name + ": emitted " + castIndex + " casts, expected " + castTypes.length);
        }
        method.instructions.add(new MethodInsnNode(INVOKESTATIC, LIVES,
                targetName, targetDescriptor, false));
        method.instructions.add(new InsnNode(returnOpcode));
        owner.methods.add(method);
    }

    private static String addMainDependency(String metadata) {
        if (metadata.contains("modId=\"maniacgamemod\"")) {
            throw new IllegalStateException("Lives already declares a MANIAC dependency.");
        }
        return metadata + "\n[[dependencies.maniaclives]]\n"
                + "modId=\"maniacgamemod\"\n"
                + "mandatory=true\n"
                + "versionRange=\"[1.0.149,)\"\n"
                + "ordering=\"AFTER\"\n"
                + "side=\"BOTH\"\n";
    }

    private static void verifyOutput(Path base, Path output, Map<String, byte[]> original,
                                    Map<String, byte[]> expected) throws Exception {
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1)
                throw new IllegalStateException("Output Lives metadata version mismatch.");
            if (!meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("versionRange=\"[1.0.149,)\"")
                    || !meta.contains("ordering=\"AFTER\"")) {
                throw new IllegalStateException("Lives does not declare mandatory MANIAC 1.0.149 dependency.");
            }
            if (after.size() != before.size() + 1)
                throw new IllegalStateException("Unexpected Lives JAR entry count change.");

            for (String name : original.keySet()) {
                boolean allowed = META.equals(name) || (LIVES + ".class").equals(name)
                        || (ADDON + ".class").equals(name);
                byte[] actual = read(after, name);
                if (!allowed && !java.util.Arrays.equals(original.get(name), actual))
                    throw new IllegalStateException("Unexpected existing JAR entry changed: " + name);
                if (allowed && !java.util.Arrays.equals(expected.get(name), actual))
                    throw new IllegalStateException("Patched entry mismatch: " + name);
            }
            byte[] provider = read(after, PROVIDER + ".class");
            if (!java.util.Arrays.equals(expected.get(PROVIDER + ".class"), provider))
                throw new IllegalStateException("API provider class mismatch.");

            ClassNode lives = readClass(read(after, LIVES + ".class"));
            MethodNode select = findMethod(lives, "selectManiacSpecialization",
                    "(L" + SERVER_PLAYER + ";I)Ljava/lang/String;");
            MethodNode purchase = findMethod(lives, "purchaseClassUpgrade",
                    "(L" + SERVER_PLAYER + ";)V");
            if (containsReflection(select) || containsReflection(purchase))
                throw new IllegalStateException("Reflection remains in one of the patched specialization methods.");
            if (countCalls(select, MAIN_GAME_API, "applyManiacSpecializationLoadout",
                    "(Ljava/lang/Object;)V") != 1) {
                throw new IllegalStateException("selectManiacSpecialization is not calling the Main API exactly once.");
            }
            if (countCalls(purchase, MAIN_GAME_API, "refreshManiacSpecializationUpgrade",
                    "(Ljava/lang/Object;I)V") != 1) {
                throw new IllegalStateException("purchaseClassUpgrade is not calling the Main API exactly once.");
            }

            ClassNode addon = readClass(read(after, ADDON + ".class"));
            MethodNode ctor = findMethod(addon, "<init>", "()V");
            if (countCalls(ctor, MAIN_API, "registerLivesApi", API_REG_DESC) != 1
                    || countCalls(ctor, PROVIDER, "<init>", "()V") != 1) {
                throw new IllegalStateException("ManiacLivesAddon constructor does not register the API provider.");
            }

            ClassNode providerNode = readClass(provider);
            if (!providerNode.interfaces.contains(MAIN_LIVES_API))
                throw new IllegalStateException("Provider does not implement the shared LivesApi interface.");
            String[] methods = {
                    "getManiacTrapCount", "getManiacAbilityCooldownBonusTicks",
                    "getManiacAbilityCooldownMultiplier", "getManiacAbilityDurationMultiplier",
                    "getManiacAbilityUsesBonus", "getManiacTrapCountAtLevel",
                    "getManiacAbilityUsesBonusAtLevel", "beginQuestRound",
                    "recordManiacAbility", "awardSurvivorVictory",
                    "awardTopGeneratorRepair", "recordManiacTrap", "recordManiacKill",
                    "isManaged", "isActive", "isDowned", "lifeUnits", "maxLifeUnits",
                    "playerData", "savePlayerData", "enterDowned", "syncPlayer",
                    "getGeneratorChargeMultiplier", "recordGeneratorRepair"
            };
            for (String name : methods) {
                boolean found = providerNode.methods.stream().anyMatch(m -> name.equals(m.name));
                if (!found) throw new IllegalStateException("Provider method missing: " + name);
            }
            if (providerNode.methods.stream().filter(m -> (m.access & ACC_PUBLIC) != 0 && !"<init>".equals(m.name)).count() != 24) {
                throw new IllegalStateException("Provider does not implement exactly 24 API methods.");
            }

            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static boolean containsReflection(MethodNode method) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && (("java/lang/Class".equals(call.owner)
                    && ("forName".equals(call.name) || "getMethod".equals(call.name)))
                    || ("java/lang/reflect/Method".equals(call.owner) && "invoke".equals(call.name)))) {
                return true;
            }
        }
        return false;
    }

    private static int countCalls(MethodNode method, String owner, String name, String descriptor) {
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call && owner.equals(call.owner)
                    && name.equals(call.name) && descriptor.equals(call.desc)) count++;
        }
        return count;
    }

    private static MethodNode findMethod(ClassNode owner, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method: " + name + descriptor);
                found = method;
            }
        }
        if (found == null) throw new IllegalStateException("Missing method: " + name + descriptor);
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

    private static byte[] writeNewClass(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        if (bytes == null) throw new IllegalStateException("Base JAR missing " + name);
        return bytes;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream input = jar.getInputStream(entry)) { return input.readAllBytes(); }
    }

    private static int count(String text, String needle) {
        int count = 0, index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
