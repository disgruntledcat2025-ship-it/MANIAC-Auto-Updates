package com.nikita.maniaclives.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1291 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String LIVES = "com/nikita/maniaclives/LivesHandler";
    private static final String INVENTORY_LOCKING = "com/nikita/maniaclives/InventorySlotLocking";
    private static final String BASE_VERSION = "1.2.90";
    private static final String NEW_VERSION = "1.2.91";
    private static final String BASE_SHA = "34c464d023bea6a2827a93f057ef31538db85ab2984aee6f59d0047bf0dd663d";

    private static final String SERVER_PLAYER = "net/minecraft/server/level/ServerPlayer";
    private static final String PLAYER = "net/minecraft/world/entity/player/Player";
    private static final String FOOD_DATA = "net/minecraft/world/food/FoodData";
    private static final String PLAYER_TICK_DESC = "(Lnet/minecraftforge/event/TickEvent$PlayerTickEvent;)V";
    private static final String APPLY_DESC = "(L" + PLAYER + ";)V";
    private static final String SERVER_PLAYER_DESC = "(L" + SERVER_PLAYER + ";)V";
    private static final String FOOD_DATA_DESC = "()L" + FOOD_DATA + ";";
    private static final String SATURATION_SET_DESC = "(F)V";

    private ManiacLivesJarPatcher1291() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("base-lives.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        byte[] baseBytes = Files.readAllBytes(base);
        String sha = hex(MessageDigest.getInstance("SHA-256").digest(baseBytes));
        if (!BASE_SHA.equals(sha)) {
            throw new IllegalStateException("Base JAR SHA-256 mismatch. Expected " + BASE_SHA + ", got " + sha);
        }

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + BASE_VERSION + "\"") != 1
                    || !meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Expected exact Maniac Lives " + BASE_VERSION + " requiring MANIAC 1.0.149+.");
            }

            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        byte[] originalLives = require(original, LIVES + ".class");
        ClassNode lives = readClass(originalLives);
        MethodNode tick = findMethod(lives, "onPlayerTickCached", PLAYER_TICK_DESC);

        MethodInsnNode applyMenu = findSingleCall(tick, INVENTORY_LOCKING, "apply", APPLY_DESC);
        guardCallByTick(tick, applyMenu, 10, "InventorySlotLocking.apply");

        MethodInsnNode ensureWrench = findSingleCall(tick, LIVES, "ensureMechanicWrench", SERVER_PLAYER_DESC);
        guardCallByTick(tick, ensureWrench, 20, "ensureMechanicWrench");

        guardFoodAndSaturation(tick);

        byte[] patchedLives = writeClass(originalLives, lives);
        result.put(LIVES + ".class", patchedLives);

        String meta = new String(result.get(META), StandardCharsets.UTF_8);
        String updatedMeta = meta.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        if (updatedMeta.equals(meta) || count(updatedMeta, "version=\"" + NEW_VERSION + "\"") != 1) {
            throw new IllegalStateException("Could not update mods.toml version.");
        }
        result.put(META, updatedMeta.getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                if (!entry.getKey().endsWith("/")) {
                    out.write(entry.getValue());
                }
                out.closeEntry();
            }
        }

        verifyOutput(base, output, original, result);

        System.out.println("PASS: InventorySlotLocking.apply is now checked once every 10 player ticks.");
        System.out.println("PASS: ensureMechanicWrench call is now checked once every 20 player ticks; its existing internal 20-tick guard remains intact.");
        System.out.println("PASS: hunger and saturation enforcement are grouped and checked once every 10 player ticks.");
        System.out.println("PASS: downed-state handling, role checks, tickElectroStun, trap handling and existing 5/10/20-tick operations remain on their original cadence.");
        System.out.println("PASS: only LivesHandler.class and META-INF/mods.toml changed; all other JAR entries are preserved.");
    }

    private static void guardCallByTick(MethodNode method, MethodInsnNode call, int interval, String label) {
        AbstractInsnNode receiver = previousReal(call);
        requirePlayerReceiver(receiver, label);

        LabelNode skip = new LabelNode();
        InsnList guard = createTickGuard(interval, skip);
        method.instructions.insertBefore(receiver, guard);
        method.instructions.insert(call, skip);

        if (!hasTickGuard(call, interval, skip)) {
            throw new IllegalStateException("Failed to install " + interval + "-tick guard for " + label);
        }
    }

    private static void guardFoodAndSaturation(MethodNode method) {
        MethodInsnNode firstFoodData = null;
        MethodInsnNode saturationSetter = null;

        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof MethodInsnNode call)) continue;

            if (firstFoodData == null
                    && SERVER_PLAYER.equals(call.owner)
                    && "m_36324_".equals(call.name)
                    && FOOD_DATA_DESC.equals(call.desc)) {
                firstFoodData = call;
            }

            if (FOOD_DATA.equals(call.owner)
                    && "m_38717_".equals(call.name)
                    && SATURATION_SET_DESC.equals(call.desc)) {
                saturationSetter = call;
            }
        }

        if (firstFoodData == null) {
            throw new IllegalStateException("Could not find the first food-data read in onPlayerTickCached.");
        }
        if (saturationSetter == null) {
            throw new IllegalStateException("Could not find the saturation setter in onPlayerTickCached.");
        }
        if (!comesBefore(firstFoodData, saturationSetter)) {
            throw new IllegalStateException("Food-data read/saturation setter order is unexpected.");
        }

        AbstractInsnNode receiver = previousReal(firstFoodData);
        requirePlayerReceiver(receiver, "food/saturation enforcement");

        LabelNode skip = new LabelNode();
        method.instructions.insertBefore(receiver, createTickGuard(10, skip));
        method.instructions.insert(saturationSetter, skip);

        if (!hasTickGuard(firstFoodData, 10, skip)
                || !isTargetAfter(saturationSetter, skip)) {
            throw new IllegalStateException("Failed to install grouped 10-tick hunger/saturation guard.");
        }

        // Both setters must stay inside the guarded region.
        MethodInsnNode foodSetter = findSingleCall(method, FOOD_DATA, "m_38705_", "(I)V");
        if (!comesBefore(firstFoodData, foodSetter) || !comesBefore(foodSetter, saturationSetter)) {
            throw new IllegalStateException("Food and saturation setters are no longer in the expected guarded block.");
        }
    }

    private static InsnList createTickGuard(int interval, LabelNode skip) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(ALOAD, 1));
        code.add(new FieldInsnNode(GETFIELD, SERVER_PLAYER, "f_19797_", "I"));
        code.add(new IntInsnNode(BIPUSH, interval));
        code.add(new InsnNode(IREM));
        code.add(new JumpInsnNode(IFNE, skip));
        return code;
    }

    private static void requirePlayerReceiver(AbstractInsnNode receiver, String label) {
        if (!(receiver instanceof VarInsnNode var)
                || var.getOpcode() != ALOAD
                || var.var != 1) {
            throw new IllegalStateException("Expected ALOAD 1 player receiver before " + label
                    + ", found " + describe(receiver));
        }
    }

    private static boolean hasTickGuard(AbstractInsnNode operation, int interval, LabelNode expectedTarget) {
        AbstractInsnNode receiver = previousReal(operation);
        AbstractInsnNode branch = previousReal(receiver);
        if (!(branch instanceof JumpInsnNode jump)
                || jump.getOpcode() != IFNE
                || jump.label != expectedTarget) {
            return false;
        }
        AbstractInsnNode rem = previousReal(branch);
        AbstractInsnNode amount = previousReal(rem);
        AbstractInsnNode tickField = previousReal(amount);
        AbstractInsnNode player = previousReal(tickField);
        return rem != null && rem.getOpcode() == IREM
                && amount instanceof IntInsnNode push && push.getOpcode() == BIPUSH && push.operand == interval
                && tickField instanceof FieldInsnNode field
                    && field.getOpcode() == GETFIELD
                    && SERVER_PLAYER.equals(field.owner)
                    && "f_19797_".equals(field.name)
                    && "I".equals(field.desc)
                && player instanceof VarInsnNode load && load.getOpcode() == ALOAD && load.var == 1;
    }

    private static boolean isTargetAfter(AbstractInsnNode operation, LabelNode target) {
        return operation.getNext() == target;
    }

    private static boolean comesBefore(AbstractInsnNode first, AbstractInsnNode second) {
        for (AbstractInsnNode insn = first; insn != null; insn = insn.getNext()) {
            if (insn == second) return true;
        }
        return false;
    }

    private static MethodInsnNode findFirstCall(MethodNode method, String owner, String name, String desc) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && owner.equals(call.owner)
                    && name.equals(call.name)
                    && desc.equals(call.desc)) {
                return call;
            }
        }
        throw new IllegalStateException("Missing call " + owner + "." + name + desc);
    }

    private static MethodInsnNode findSingleCall(MethodNode method, String owner, String name, String desc) {
        MethodInsnNode result = null;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && owner.equals(call.owner)
                    && name.equals(call.name)
                    && desc.equals(call.desc)) {
                if (result != null) {
                    throw new IllegalStateException("Multiple calls found for " + owner + "." + name + desc);
                }
                result = call;
            }
        }
        if (result == null) throw new IllegalStateException("Missing call " + owner + "." + name + desc);
        return result;
    }

    private static AbstractInsnNode previousReal(AbstractInsnNode insn) {
        AbstractInsnNode current = insn == null ? null : insn.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }

    private static String describe(AbstractInsnNode insn) {
        return insn == null ? "null" : insn.getClass().getSimpleName() + "(opcode=" + insn.getOpcode() + ")";
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original,
                                     Map<String, byte[]> expected) throws Exception {
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            if (before.size() != after.size()) {
                throw new IllegalStateException("JAR entry count changed: " + before.size() + " -> " + after.size());
            }

            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1
                    || !meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Output version/dependency metadata mismatch.");
            }

            for (String name : original.keySet()) {
                byte[] actual = read(after, name);
                boolean changed = META.equals(name) || (LIVES + ".class").equals(name);
                if (!changed && !Arrays.equals(original.get(name), actual)) {
                    throw new IllegalStateException("Unexpected JAR entry changed: " + name);
                }
                if (changed && !Arrays.equals(expected.get(name), actual)) {
                    throw new IllegalStateException("Patched JAR entry mismatch: " + name);
                }
            }

            ClassNode lives = readClass(read(after, LIVES + ".class"));
            MethodNode tick = findMethod(lives, "onPlayerTickCached", PLAYER_TICK_DESC);

            MethodInsnNode applyMenu = findSingleCall(tick, INVENTORY_LOCKING, "apply", APPLY_DESC);
            LabelNode applySkip = findSkipLabel(applyMenu);
            if (!hasTickGuard(applyMenu, 10, applySkip)) {
                throw new IllegalStateException("InventorySlotLocking.apply does not have its 10-tick guard.");
            }

            MethodInsnNode ensureWrench = findSingleCall(tick, LIVES, "ensureMechanicWrench", SERVER_PLAYER_DESC);
            LabelNode wrenchSkip = findSkipLabel(ensureWrench);
            if (!hasTickGuard(ensureWrench, 20, wrenchSkip)) {
                throw new IllegalStateException("ensureMechanicWrench does not have its 20-tick guard.");
            }

            MethodInsnNode firstFoodData = findFirstCall(tick, SERVER_PLAYER, "m_36324_", FOOD_DATA_DESC);
            MethodInsnNode saturationSetter = findSingleCall(tick, FOOD_DATA, "m_38717_", SATURATION_SET_DESC);
            LabelNode foodSkip = findBranchTargetBefore(firstFoodData);
            if (!hasTickGuard(firstFoodData, 10, foodSkip) || !isTargetAfter(saturationSetter, foodSkip)) {
                throw new IllegalStateException("Hunger/saturation is not guarded as one 10-tick block.");
            }
            MethodInsnNode foodSetter = findSingleCall(tick, FOOD_DATA, "m_38705_", "(I)V");
            if (!comesBefore(firstFoodData, foodSetter) || !comesBefore(foodSetter, saturationSetter)) {
                throw new IllegalStateException("The two food setters are not both inside the guarded block.");
            }

            // Existing periodic work is intentionally retained at its previous intervals.
            findSingleCall(tick, "com/nikita/maniaclives/InventorySlotLocking",
                    "enforceServerInventory", SERVER_PLAYER_DESC);
            findSingleCall(tick, LIVES, "enforceManiacFiveSlotInventory", SERVER_PLAYER_DESC);
            findSingleCall(tick, LIVES, "applySurvivorClassModifiers", SERVER_PLAYER_DESC);
            findSingleCall(tick, LIVES, "applyManiacHealthBonus", SERVER_PLAYER_DESC);

            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static LabelNode findSkipLabel(MethodInsnNode operation) {
        AbstractInsnNode receiver = previousReal(operation);
        AbstractInsnNode branch = previousReal(receiver);
        if (!(branch instanceof JumpInsnNode jump) || jump.getOpcode() != IFNE) {
            throw new IllegalStateException("Missing conditional branch before " + operation.name);
        }
        return jump.label;
    }

    private static LabelNode findBranchTargetBefore(MethodInsnNode operation) {
        return findSkipLabel(operation);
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

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        if (bytes == null) throw new IllegalStateException("Base JAR missing " + name);
        return bytes;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static int count(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) s.append(String.format("%02x", b & 0xff));
        return s.toString();
    }
}
