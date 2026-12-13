package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher136 {
    private static final String META = "META-INF/mods.toml";
    private static final String CORE = "com/maniacgamemod/ManiacGameMod.class";
    private static final String SETTINGS = "com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String CHARGE_HOOK = "com/maniacgamemod/IcicleChargeHooks.class";
    private static final String MPM_TEXTURES = "noppes/mpm/ModelData";
    private ManiacJarPatcher136() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base = Path.of(args[0]), patch = Path.of(args[1]), output = Path.of(args[2]);
        byte[] chargeHook = readEntry(patch, CHARGE_HOOK);
        int freezeEffect = 0, walkTrigger = 0, threeCharges = 0, resetHook = 0, previewTexture = 0;
        output.toAbsolutePath().getParent().toFile().mkdirs();
        Set<String> written = new HashSet<>();

        try (JarFile src = new JarFile(base.toFile());
             JarOutputStream dst = new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry = src.getJarEntry(META);
            if (metaEntry == null) throw new IllegalStateException("Missing MANIAC metadata");
            String meta;
            try (var in = src.getInputStream(metaEntry)) {
                meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!meta.contains("version=\"1.0.135\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.135 base JAR");
            }

            Enumeration<JarEntry> entries = src.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                byte[] data;
                try (var in = src.getInputStream(old)) { data = in.readAllBytes(); }

                if (name.equals(META)) {
                    data = meta.replaceFirst("version=\\"1\\.0\\.135\\"",
                            "version=\\"1.0.136\\"").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if (name.equals(CORE)) {
                    ClassNode node = read(data);
                    freezeEffect = replaceYetiFreezeEffect(node);
                    walkTrigger = widenWalkingTrigger(node);
                    threeCharges = setYetiLoadoutToThree(node);
                    resetHook = injectChargeRoundReset(node);
                    data = write(node);
                } else if (name.equals(SETTINGS)) {
                    ClassNode node = read(data);
                    previewTexture = preserveLocalManiacSkinUrl(node);
                    data = write(node);
                }
                put(dst, name, data, old.getTime(), written);
            }
            put(dst, CHARGE_HOOK, chargeHook, -1L, written);
        }

        require("Yeti freeze effect corrected from blindness to slowness", freezeEffect, 1);
        require("walk-under trigger range widened", walkTrigger, 1);
        require("Yeti loadout reduced to three icicle charges", threeCharges, 1);
        require("new-round charge reset hook", resetHook, 1);
        require("Maniac preview retains the selected local skin texture", previewTexture, 1);

        try (JarFile result = new JarFile(output.toFile())) {
            if (result.testZip() != null) throw new IllegalStateException("JAR integrity check failed");
            for (String path : new String[] {
                    CORE, SETTINGS, CHARGE_HOOK,
                    "assets/maniacgamemod/textures/entity/jason_skin.png",
                    "assets/maniacgamemod/textures/entity/scream_skin.png",
                    "assets/maniacgamemod/textures/entity/yeti_skin.png"
            }) {
                if (result.getEntry(path) == null) throw new IllegalStateException("Missing required JAR entry: " + path);
            }
            String resultMeta;
            try (var in = result.getInputStream(result.getJarEntry(META))) {
                resultMeta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!resultMeta.contains("version=\"1.0.136\"")) throw new IllegalStateException("Output version mismatch");
            Enumeration<JarEntry> verified = result.entries();
            while (verified.hasMoreElements()) {
                JarEntry entry = verified.nextElement();
                try (var in = result.getInputStream(entry)) { in.transferTo(java.io.OutputStream.nullOutputStream()); }
            }
        }
        System.out.println("PASS: correct slowness freeze marker; 6-block walking trigger zone; 3 icicle placements then 600-tick recharge; selected MPM local skin URL preserved in preview; archive validated.");
    }

    private static int replaceYetiFreezeEffect(ClassNode node) {
        int changed = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("applyYetiFreeze")
                    || !method.desc.equals("(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;)V")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC
                        && field.owner.equals("net/minecraft/world/effect/MobEffects")
                        && field.name.equals("f_19610_")
                        && field.desc.equals("Lnet/minecraft/world/effect/MobEffect;")) {
                    field.name = "f_19597_";
                    changed++;
                }
            }
        }
        return changed;
    }

    private static int widenWalkingTrigger(ClassNode node) {
        int changed = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("isUnderYetiIcicle")
                    || !method.desc.equals("(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/core/BlockPos;)Z")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode constant && constant.cst instanceof Double value
                        && Math.abs(value - 3.5D) < 0.000001D) {
                    constant.cst = 5.5D;
                    changed++;
                }
            }
        }
        return changed;
    }

    private static int setYetiLoadoutToThree(ClassNode node) {
        int changed = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("giveYetiEquipment")
                    || !method.desc.equals("(Lnet/minecraft/server/level/ServerPlayer;)V")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode text && "maniacgamemod:icicle_trap".equals(text.cst)) {
                    AbstractInsnNode next = nextCode(insn);
                    Integer value = readInt(next);
                    if (value != null && value == 5) {
                        method.instructions.set(next, integerInsn(3));
                        changed++;
                    }
                }
            }
        }
        return changed;
    }

    private static int injectChargeRoundReset(ClassNode node) {
        int changed = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("giveYetiEquipment")
                    || !method.desc.equals("(Lnet/minecraft/server/level/ServerPlayer;)V")) continue;
            InsnList hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                    "com/maniacgamemod/IcicleChargeHooks", "resetForNewRound",
                    "(Lnet/minecraft/server/level/ServerPlayer;)V", false));
            method.instructions.insert(hook);
            changed++;
        }
        return changed;
    }

    private static int preserveLocalManiacSkinUrl(ClassNode node) {
        int changed = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("renderManiacPreviewModel")
                    || !method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIF)Z")) continue;
            int textureIdLocal = -1;
            if (method.localVariables != null) {
                for (LocalVariableNode local : method.localVariables) {
                    if (local.name.equals("textureId") && local.desc.equals("Ljava/lang/String;")) {
                        textureIdLocal = local.index;
                        break;
                    }
                }
            }
            if (textureIdLocal < 0) throw new IllegalStateException("Could not locate textureId local in maniac preview");
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTFIELD
                        && field.owner.equals(MPM_TEXTURES) && field.name.equals("url")
                        && field.desc.equals("Ljava/lang/String;")) {
                    AbstractInsnNode previous = previousCode(insn);
                    if (previous instanceof LdcInsnNode constant && "".equals(constant.cst)) {
                        method.instructions.set(previous, new VarInsnNode(Opcodes.ALOAD, textureIdLocal));
                        changed++;
                    }
                }
                insn = next;
            }
        }
        return changed;
    }

    private static byte[] readEntry(Path jar, String name) throws Exception {
        try (JarFile file = new JarFile(jar.toFile())) {
            JarEntry entry = file.getJarEntry(name);
            if (entry == null) throw new IllegalStateException("Patch JAR missing " + name);
            try (InputStream in = file.getInputStream(entry)) { return in.readAllBytes(); }
        }
    }

    private static void require(String label, int actual, int expected) {
        if (actual != expected) throw new IllegalStateException("Expected " + expected + " " + label + ", found " + actual);
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static AbstractInsnNode previousCode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getPrevious();
        while (current != null && (current instanceof LabelNode || current instanceof LineNumberNode
                || current instanceof FrameNode)) current = current.getPrevious();
        return current;
    }

    private static AbstractInsnNode nextCode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getNext();
        while (current != null && (current instanceof LabelNode || current instanceof LineNumberNode
                || current instanceof FrameNode)) current = current.getNext();
        return current;
    }

    private static Integer readInt(AbstractInsnNode node) {
        if (node == null) return null;
        int opcode = node.getOpcode();
        if (opcode == Opcodes.ICONST_M1) return -1;
        if (opcode >= Opcodes.ICONST_0 && opcode <= Opcodes.ICONST_5) return opcode - Opcodes.ICONST_0;
        if (node instanceof IntInsnNode value) return value.operand;
        if (node instanceof LdcInsnNode value && value.cst instanceof Integer number) return number;
        return null;
    }

    private static AbstractInsnNode integerInsn(int value) {
        if (value == 0) return new InsnNode(Opcodes.ICONST_0);
        if (value == 1) return new InsnNode(Opcodes.ICONST_1);
        if (value == 2) return new InsnNode(Opcodes.ICONST_2);
        if (value == 3) return new InsnNode(Opcodes.ICONST_3);
        if (value == 4) return new InsnNode(Opcodes.ICONST_4);
        if (value == 5) return new InsnNode(Opcodes.ICONST_5);
        if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) return new IntInsnNode(Opcodes.BIPUSH, value);
        return new LdcInsnNode(value);
    }

    private static void put(JarOutputStream dst, String name, byte[] data, long time, Set<String> written) throws Exception {
        if (!written.add(name)) throw new IllegalStateException("Duplicate JAR entry: " + name);
        JarEntry entry = new JarEntry(name);
        if (time >= 0L) entry.setTime(time);
        dst.putNextEntry(entry);
        dst.write(data);
        dst.closeEntry();
    }
}
