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

public final class ManiacLivesJarPatcher1286 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String LIVES = "com/nikita/maniaclives/LivesHandler";
    private static final String TASER = "com/nikita/maniaclives/TaserBatterySpawner";
    private static final String FLASHLIGHT = "com/nikita/maniaclives/FlashlightSpawner";
    private static final String BASE_VERSION = "1.2.85";
    private static final String NEW_VERSION = "1.2.86";
    private static final String SERVER = "net/minecraft/server/MinecraftServer";
    private static final String SERVER_PLAYER = "net/minecraft/server/level/ServerPlayer";
    private static final String SERVER_LEVEL = "net/minecraft/server/level/ServerLevel";
    private static final String PLAYER = "net/minecraft/world/entity/player/Player";
    private static final String MAP_DESC = "Ljava/util/Map;";
    private static final String ROUND_MAP = "ROUND_SPAWNED_FOR_SERVER";
    private static final String SPAWN_DESC = "(L" + SERVER_LEVEL + ";)V";

    private ManiacLivesJarPatcher1286() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("base.jar output.jar");
        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + BASE_VERSION + "\"") != 1)
                throw new IllegalStateException("Expected exact Maniac Lives " + BASE_VERSION + " base.");
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        result.put(LIVES + ".class", patchLives(require(original, LIVES + ".class")));
        result.put(TASER + ".class", patchSpawner(require(original, TASER + ".class"), TASER, "net/minecraft/world/phys/AABB"));
        result.put(FLASHLIGHT + ".class", patchSpawner(require(original, FLASHLIGHT + ".class"), FLASHLIGHT, "java/util/HashSet"));

        String meta = new String(result.get(META), StandardCharsets.UTF_8);
        result.put(META, meta.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"").getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        verifyJar(base, output, original, result);
        System.out.println("PASS: startRound no longer calls either world spawner.");
        System.out.println("PASS: onServerTick invokes one per-server, per-round coordinator.");
        System.out.println("PASS: coordinator preserves the round marker while the server has no managed players online.");
        System.out.println("PASS: both spawners no longer use the 200-tick LAST_SPAWN_TICK gate.");
        System.out.println("PASS: only LivesHandler.class, both spawner classes, and mods.toml changed.");
    }

    private static byte[] patchLives(byte[] bytes) {
        ClassNode node = readClass(bytes);
        MethodNode startRound = findMethod(node, "startRound", "(L" + SERVER_PLAYER + ";)V");
        removeSpawnerCall(startRound, TASER);
        removeSpawnerCall(startRound, FLASHLIGHT);
        if (countCalls(startRound, TASER, "spawnForRound", SPAWN_DESC) != 0
                || countCalls(startRound, FLASHLIGHT, "spawnForRound", SPAWN_DESC) != 0)
            throw new IllegalStateException("startRound still contains a world spawner call.");

        addRoundCoordinatorField(node);
        addRoundCoordinatorMethod(node);
        injectCoordinatorCall(findMethod(node, "onServerTick",
                "(Lnet/minecraftforge/event/TickEvent$ServerTickEvent;)V"));

        MethodNode coordinator = findMethod(node, "tickRoundSpawners", "(L" + SERVER + ";)V");
        if (countCalls(coordinator, TASER, "spawnForRound", SPAWN_DESC) != 1
                || countCalls(coordinator, FLASHLIGHT, "spawnForRound", SPAWN_DESC) != 1)
            throw new IllegalStateException("Coordinator must call each spawner exactly once.");
        if (countCalls(findMethod(node, "onServerTick",
                "(Lnet/minecraftforge/event/TickEvent$ServerTickEvent;)V"),
                LIVES, "tickRoundSpawners", "(L" + SERVER + ";)V") != 1)
            throw new IllegalStateException("onServerTick must call the coordinator exactly once.");

        return writeClass(bytes, node);
    }

    private static void removeSpawnerCall(MethodNode method, String owner) {
        int removed = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
            AbstractInsnNode next = insn.getNext();
            if (insn instanceof MethodInsnNode call && owner.equals(call.owner)
                    && "spawnForRound".equals(call.name) && SPAWN_DESC.equals(call.desc)) {
                AbstractInsnNode levelCall = previousOpcodeInsn(call);
                AbstractInsnNode playerLoad = previousOpcodeInsn(levelCall);
                if (!(levelCall instanceof MethodInsnNode level)
                        || level.getOpcode() != INVOKEVIRTUAL
                        || !SERVER_PLAYER.equals(level.owner)
                        || !"m_284548_".equals(level.name)
                        || !("()L" + SERVER_LEVEL + ";").equals(level.desc)
                        || !(playerLoad instanceof VarInsnNode load)
                        || load.getOpcode() != ALOAD || load.var != 0) {
                    throw new IllegalStateException("Unexpected spawner call argument sequence in startRound for " + owner);
                }
                method.instructions.remove(playerLoad);
                method.instructions.remove(levelCall);
                method.instructions.remove(call);
                removed++;
            }
            insn = next;
        }
        if (removed != 1) throw new IllegalStateException("Expected exactly one " + owner + " call in startRound, removed " + removed);
    }

    private static AbstractInsnNode previousOpcodeInsn(AbstractInsnNode from) {
        AbstractInsnNode current = from == null ? null : from.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }

    private static void addRoundCoordinatorField(ClassNode node) {
        for (FieldNode field : node.fields) {
            if (ROUND_MAP.equals(field.name))
                throw new IllegalStateException("Coordinator field already exists.");
        }
        node.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC | ACC_FINAL,
                ROUND_MAP, MAP_DESC, "Ljava/util/Map<L" + SERVER + ";Ljava/lang/Boolean;>;", null));

        MethodNode clinit = null;
        for (MethodNode method : node.methods) if ("<clinit>".equals(method.name)) clinit = method;
        if (clinit == null) {
            clinit = new MethodNode(ACC_STATIC, "<clinit>", "()V", null, null);
            clinit.instructions.add(new InsnNode(RETURN));
            node.methods.add(clinit);
        }
        AbstractInsnNode returnInsn = null;
        for (AbstractInsnNode insn = clinit.instructions.getFirst(); insn != null; insn = insn.getNext())
            if (insn.getOpcode() == RETURN) returnInsn = insn;
        if (returnInsn == null) throw new IllegalStateException("LivesHandler <clinit> has no RETURN.");
        InsnList init = new InsnList();
        init.add(new TypeInsnNode(NEW, "java/util/WeakHashMap"));
        init.add(new InsnNode(DUP));
        init.add(new MethodInsnNode(INVOKESPECIAL, "java/util/WeakHashMap", "<init>", "()V", false));
        init.add(new FieldInsnNode(PUTSTATIC, LIVES, ROUND_MAP, MAP_DESC));
        clinit.instructions.insertBefore(returnInsn, init);
    }

    private static void addRoundCoordinatorMethod(ClassNode node) {
        MethodNode method = new MethodNode(ACC_PRIVATE | ACC_STATIC | ACC_SYNCHRONIZED,
                "tickRoundSpawners", "(L" + SERVER + ";)V", null, null);
        InsnList insn = method.instructions;
        LabelNode serverPresent = new LabelNode();
        LabelNode loop = new LabelNode();
        LabelNode afterLoop = new LabelNode();
        LabelNode activeFound = new LabelNode();
        LabelNode resetOrDone = new LabelNode();
        LabelNode done = new LabelNode();

        insn.add(new VarInsnNode(ALOAD, 0));
        insn.add(new JumpInsnNode(IFNONNULL, serverPresent));
        insn.add(new InsnNode(RETURN));
        insn.add(serverPresent);

        insn.add(new InsnNode(ICONST_0));
        insn.add(new VarInsnNode(ISTORE, 1)); // anyManaged
        insn.add(new InsnNode(ACONST_NULL));
        insn.add(new VarInsnNode(ASTORE, 4)); // activePlayer

        insn.add(new VarInsnNode(ALOAD, 0));
        insn.add(new MethodInsnNode(INVOKEVIRTUAL, SERVER, "m_6846_",
                "()Lnet/minecraft/server/players/PlayerList;", false));
        insn.add(new MethodInsnNode(INVOKEVIRTUAL, "net/minecraft/server/players/PlayerList",
                "m_11314_", "()Ljava/util/List;", false));
        insn.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List",
                "iterator", "()Ljava/util/Iterator;", true));
        insn.add(new VarInsnNode(ASTORE, 2));

        insn.add(loop);
        insn.add(new VarInsnNode(ALOAD, 2));
        insn.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Iterator",
                "hasNext", "()Z", true));
        insn.add(new JumpInsnNode(IFEQ, afterLoop));
        insn.add(new VarInsnNode(ALOAD, 2));
        insn.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Iterator",
                "next", "()Ljava/lang/Object;", true));
        insn.add(new TypeInsnNode(CHECKCAST, SERVER_PLAYER));
        insn.add(new VarInsnNode(ASTORE, 3));

        insn.add(new VarInsnNode(ALOAD, 3));
        insn.add(new MethodInsnNode(INVOKESTATIC, LIVES, "isManaged",
                "(L" + PLAYER + ";)Z", false));
        insn.add(new JumpInsnNode(IFEQ, loop));
        insn.add(new InsnNode(ICONST_1));
        insn.add(new VarInsnNode(ISTORE, 1));
        insn.add(new VarInsnNode(ALOAD, 3));
        insn.add(new MethodInsnNode(INVOKESTATIC, LIVES, "active",
                "(L" + PLAYER + ";)Z", false));
        insn.add(new JumpInsnNode(IFEQ, loop));
        insn.add(new VarInsnNode(ALOAD, 3));
        insn.add(new VarInsnNode(ASTORE, 4));
        insn.add(new JumpInsnNode(GOTO, afterLoop));

        insn.add(afterLoop);
        insn.add(new VarInsnNode(ALOAD, 4));
        insn.add(new JumpInsnNode(IFNONNULL, activeFound));

        // An online managed roster with no active players marks the end of a round.
        // An empty/non-managed roster deliberately preserves TRUE for late joins.
        insn.add(new VarInsnNode(ILOAD, 1));
        insn.add(new JumpInsnNode(IFEQ, done));
        insn.add(new FieldInsnNode(GETSTATIC, LIVES, ROUND_MAP, MAP_DESC));
        insn.add(new VarInsnNode(ALOAD, 0));
        insn.add(new FieldInsnNode(GETSTATIC, "java/lang/Boolean", "FALSE", "Ljava/lang/Boolean;"));
        insn.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Map", "put",
                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", true));
        insn.add(new InsnNode(POP));
        insn.add(new JumpInsnNode(GOTO, done));

        insn.add(activeFound);
        insn.add(new FieldInsnNode(GETSTATIC, LIVES, ROUND_MAP, MAP_DESC));
        insn.add(new VarInsnNode(ALOAD, 0));
        insn.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Map", "get",
                "(Ljava/lang/Object;)Ljava/lang/Object;", true));
        insn.add(new FieldInsnNode(GETSTATIC, "java/lang/Boolean", "TRUE", "Ljava/lang/Boolean;"));
        insn.add(new JumpInsnNode(IF_ACMPEQ, done));

        // Claim this round before spawning, so another player/tick cannot duplicate it.
        insn.add(new FieldInsnNode(GETSTATIC, LIVES, ROUND_MAP, MAP_DESC));
        insn.add(new VarInsnNode(ALOAD, 0));
        insn.add(new FieldInsnNode(GETSTATIC, "java/lang/Boolean", "TRUE", "Ljava/lang/Boolean;"));
        insn.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Map", "put",
                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", true));
        insn.add(new InsnNode(POP));

        insn.add(new VarInsnNode(ALOAD, 4));
        insn.add(new MethodInsnNode(INVOKEVIRTUAL, SERVER_PLAYER, "m_284548_",
                "()L" + SERVER_LEVEL + ";", false));
        insn.add(new VarInsnNode(ASTORE, 5));
        insn.add(new VarInsnNode(ALOAD, 5));
        insn.add(new MethodInsnNode(INVOKESTATIC, TASER, "spawnForRound", SPAWN_DESC, false));
        insn.add(new VarInsnNode(ALOAD, 5));
        insn.add(new MethodInsnNode(INVOKESTATIC, FLASHLIGHT, "spawnForRound", SPAWN_DESC, false));

        insn.add(done);
        insn.add(new InsnNode(RETURN));
        node.methods.add(method);
    }

    private static void injectCoordinatorCall(MethodNode onServerTick) {
        AbstractInsnNode anchor = null;
        for (AbstractInsnNode insn = onServerTick.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field && field.getOpcode() == GETSTATIC
                    && LIVES.equals(field.owner) && "serverTickCounter".equals(field.name)
                    && "J".equals(field.desc)) {
                anchor = insn;
                break;
            }
        }
        if (anchor == null) throw new IllegalStateException("Could not find serverTickCounter anchor in onServerTick.");
        InsnList call = new InsnList();
        call.add(new VarInsnNode(ALOAD, 0));
        call.add(new MethodInsnNode(INVOKEVIRTUAL,
                "net/minecraftforge/event/TickEvent$ServerTickEvent", "getServer",
                "()L" + SERVER + ";", false));
        call.add(new MethodInsnNode(INVOKESTATIC, LIVES, "tickRoundSpawners",
                "(L" + SERVER + ";)V", false));
        onServerTick.instructions.insertBefore(anchor, call);
    }

    private static byte[] patchSpawner(byte[] bytes, String owner, String firstNewType) {
        ClassNode node = readClass(bytes);
        MethodNode spawn = findMethod(node, "spawnForRound", SPAWN_DESC);

        AbstractInsnNode timeStore = null;
        for (AbstractInsnNode insn = spawn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof VarInsnNode var && var.getOpcode() == LSTORE && var.var == 1) {
                timeStore = insn;
                break;
            }
        }
        if (timeStore == null) throw new IllegalStateException(owner + " has no expected world-time local.");

        AbstractInsnNode firstSpawnWork = null;
        for (AbstractInsnNode insn = timeStore.getNext(); insn != null; insn = insn.getNext()) {
            if (insn instanceof TypeInsnNode type && type.getOpcode() == NEW
                    && firstNewType.equals(type.desc)) {
                firstSpawnWork = insn;
                break;
            }
        }
        if (firstSpawnWork == null) throw new IllegalStateException(owner + " first spawn-work allocation was not found.");

        for (AbstractInsnNode insn = timeStore.getNext(); insn != null && insn != firstSpawnWork; ) {
            AbstractInsnNode next = insn.getNext();
            spawn.instructions.remove(insn);
            insn = next;
        }

        int fieldsRemoved = 0;
        for (int i = node.fields.size() - 1; i >= 0; i--) {
            if ("LAST_SPAWN_TICK".equals(node.fields.get(i).name)) {
                node.fields.remove(i);
                fieldsRemoved++;
            }
        }
        if (fieldsRemoved != 1) throw new IllegalStateException(owner + ": expected one LAST_SPAWN_TICK field, removed " + fieldsRemoved);

        // Remove the now-obsolete WeakHashMap initializer from the class initializer.
        int initializerRefsRemoved = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof FieldInsnNode field && owner.equals(field.owner)
                        && "LAST_SPAWN_TICK".equals(field.name)) {
                    if (!"<clinit>".equals(method.name) || field.getOpcode() != PUTSTATIC) {
                        throw new IllegalStateException(owner + " has an unexpected remaining LAST_SPAWN_TICK reference.");
                    }
                    AbstractInsnNode initCall = previousOpcodeInsn(field);
                    AbstractInsnNode dup = previousOpcodeInsn(initCall);
                    AbstractInsnNode allocation = previousOpcodeInsn(dup);
                    if (!(initCall instanceof MethodInsnNode call)
                            || call.getOpcode() != INVOKESPECIAL
                            || !"java/util/WeakHashMap".equals(call.owner)
                            || !"<init>".equals(call.name)
                            || !(dup instanceof InsnNode duplicate) || duplicate.getOpcode() != DUP
                            || !(allocation instanceof TypeInsnNode type)
                            || type.getOpcode() != NEW || !"java/util/WeakHashMap".equals(type.desc)) {
                        throw new IllegalStateException(owner + " has an unexpected LAST_SPAWN_TICK initializer.");
                    }
                    method.instructions.remove(allocation);
                    method.instructions.remove(dup);
                    method.instructions.remove(initCall);
                    method.instructions.remove(field);
                    initializerRefsRemoved++;
                }
                insn = next;
            }
        }
        if (initializerRefsRemoved != 1) {
            throw new IllegalStateException(owner + ": expected one obsolete map initializer, removed " + initializerRefsRemoved);
        }
        if (countFieldRefs(node, owner, "LAST_SPAWN_TICK") != 0)
            throw new IllegalStateException(owner + " still references LAST_SPAWN_TICK.");
        return writeClass(bytes, node);
    }

    private static int countFieldRefs(ClassNode node, String owner, String name) {
        int count = 0;
        for (MethodNode method : node.methods)
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext())
                if (insn instanceof FieldInsnNode field && owner.equals(field.owner) && name.equals(field.name))
                    count++;
        return count;
    }

    private static int countCalls(MethodNode method, String owner, String name, String desc) {
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext())
            if (insn instanceof MethodInsnNode call && owner.equals(call.owner)
                    && name.equals(call.name) && desc.equals(call.desc)) count++;
        return count;
    }

    private static MethodNode findMethod(ClassNode node, String name, String desc) {
        MethodNode found = null;
        for (MethodNode method : node.methods) {
            if (name.equals(method.name) && desc.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method " + name + desc);
                found = method;
            }
        }
        if (found == null) throw new IllegalStateException("Missing method " + name + desc);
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

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] value = entries.get(name);
        if (value == null) throw new IllegalStateException("Base JAR is missing " + name);
        return value;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry " + name);
        try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
    }

    private static int count(String text, String needle) {
        int count = 0, index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) { count++; index += needle.length(); }
        return count;
    }

    private static void verifyJar(Path base, Path output, Map<String, byte[]> original,
                                  Map<String, byte[]> expected) throws Exception {
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1)
                throw new IllegalStateException("Output metadata version mismatch.");
            if (after.size() != before.size()) throw new IllegalStateException("JAR entry count changed.");
            for (String name : original.keySet()) {
                byte[] actual = read(after, name);
                boolean allowed = META.equals(name) || (LIVES + ".class").equals(name)
                        || (TASER + ".class").equals(name) || (FLASHLIGHT + ".class").equals(name);
                if (!allowed && !java.util.Arrays.equals(original.get(name), actual))
                    throw new IllegalStateException("Unexpected JAR entry changed: " + name);
                if (allowed && !java.util.Arrays.equals(expected.get(name), actual))
                    throw new IllegalStateException("Patched entry mismatch: " + name);
            }
            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }
}
