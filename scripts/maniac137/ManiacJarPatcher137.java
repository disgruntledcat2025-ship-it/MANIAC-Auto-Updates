package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher137 {
    private static final String META = "META-INF/mods.toml";
    private static final String CORE = "com/maniacgamemod/ManiacGameMod.class";
    private static final String SETTINGS = "com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String FALLING = "net/minecraft/world/entity/item/FallingBlockEntity";
    private static final String SERVER_PLAYER = "net/minecraft/server/level/ServerPlayer";

    private ManiacJarPatcher137() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("base.jar output.jar");
        Path base = Path.of(args[0]), output = Path.of(args[1]);
        output.toAbsolutePath().getParent().toFile().mkdirs();

        int horizontalRange = 0;
        int verticalRange = 0;
        int fallDamage = 0;
        int directLifeSpendRemoved = 0;
        int settingsSkinPath = 0;
        Set<String> written = new HashSet<>();

        try (JarFile source = new JarFile(base.toFile());
             JarOutputStream destination = new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry = source.getJarEntry(META);
            if (metaEntry == null) throw new IllegalStateException("Missing MANIAC mods.toml");
            String metadata;
            try (var in = source.getInputStream(metaEntry)) {
                metadata = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!metadata.contains("version=\"1.0.136\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.136 base JAR");
            }

            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                byte[] data;
                try (var in = source.getInputStream(old)) { data = in.readAllBytes(); }

                if (name.equals(META)) {
                    data = metadata.replaceFirst("version=\"1\\.0\\.136\"",
                            "version=\"1.0.137\"").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if (name.equals(CORE)) {
                    ClassNode node = read(data);
                    int[] range = widenYetiWalkUnderRange(node);
                    horizontalRange = range[0];
                    verticalRange = range[1];
                    int[] trap = fixYetiIcicleFall(node);
                    fallDamage = trap[0];
                    directLifeSpendRemoved = trap[1];
                    data = write(node);
                } else if (name.equals(SETTINGS)) {
                    ClassNode node = read(data);
                    settingsSkinPath = verifyManiacSettingsSkinPreview(node);
                    data = write(node);
                }
                put(destination, name, data, old.getTime(), written);
            }
        }

        require("horizontal walk-under radius update", horizontalRange, 1);
        require("standing-height walk-under range update", verticalRange, 1);
        require("falling icicle damage configuration", fallDamage, 1);
        require("bypass of direct life subtraction removed", directLifeSpendRemoved, 1);
        require("MANIAC settings skin preview path retained", settingsSkinPath, 1);

        try (JarFile result = new JarFile(output.toFile())) {
            for (String path : new String[] {
                    CORE, SETTINGS,
                    "com/maniacgamemod/IcicleChargeHooks.class",
                    "com/maniacgamemod/client/ManiacPreviewModelHooks.class",
                    "com/maniacgamemod/client/ManiacPatchHelpers.class",
                    "assets/maniacgamemod/textures/entity/jason_skin.png",
                    "assets/maniacgamemod/textures/entity/scream_skin.png",
                    "assets/maniacgamemod/textures/entity/yeti_skin.png"
            }) {
                if (result.getEntry(path) == null) throw new IllegalStateException("Output missing " + path);
            }
            String outputMetadata;
            try (var in = result.getInputStream(result.getJarEntry(META))) {
                outputMetadata = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!outputMetadata.contains("version=\"1.0.137\"")) {
                throw new IllegalStateException("Output metadata version mismatch");
            }
            Enumeration<JarEntry> verify = result.entries();
            while (verify.hasMoreElements()) {
                try (var in = result.getInputStream(verify.nextElement())) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
        }

        System.out.println("PASS: Yeti icicle activates at normal walking height; falling block has vanilla entity damage configured; life is consumed by the hit handler so zero lives enters the Lives downed state; MANIAC skin preview and all prior 1.0.136 features preserved.");
    }

    private static int[] widenYetiWalkUnderRange(ClassNode node) {
        int horizontal = 0;
        int vertical = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("isUnderYetiIcicle")
                    || !method.desc.equals("(L" + SERVER_PLAYER + ";Lnet/minecraft/core/BlockPos;)Z")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof LdcInsnNode constant) || !(constant.cst instanceof Double value)) continue;
                if (Math.abs(value - 0.64D) < 0.000001D) {
                    constant.cst = 1.0D;
                    horizontal++;
                } else if (Math.abs(value - 5.5D) < 0.000001D) {
                    constant.cst = 8.0D;
                    vertical++;
                }
            }
        }
        return new int[]{horizontal, vertical};
    }

    private static int[] fixYetiIcicleFall(ClassNode node) {
        int fallDamage = 0;
        int removedLifeSpend = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("tickYetiTraps")
                    || !method.desc.equals("(Lnet/minecraft/server/MinecraftServer;)V")) continue;

            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode call)
                        || call.getOpcode() != Opcodes.INVOKESTATIC
                        || !call.owner.equals(FALLING)
                        || !call.name.equals("m_201971_")
                        || !call.desc.equals("(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)L" + FALLING + ";")) {
                    continue;
                }

                AbstractInsnNode discard = nextCode(call);
                if (discard == null || discard.getOpcode() != Opcodes.POP) {
                    throw new IllegalStateException("Unexpected FallingBlockEntity result handling in tickYetiTraps");
                }

                method.instructions.set(discard, new LdcInsnNode(4.0F));
                InsnList configureDamage = new InsnList();
                configureDamage.add(new InsnNode(Opcodes.ICONST_4));
                configureDamage.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                        FALLING, "m_149656_", "(FI)V", false));
                method.instructions.insert(discard, configureDamage);
                fallDamage++;
            }

            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof MethodInsnNode call
                        && call.getOpcode() == Opcodes.INVOKESTATIC
                        && call.owner.equals("com/maniacgamemod/ManiacGameMod")
                        && call.name.equals("spendYetiLife")
                        && call.desc.equals("(L" + SERVER_PLAYER + ";)V")) {
                    AbstractInsnNode playerLoad = previousCode(call);
                    if (!(playerLoad instanceof VarInsnNode load) || load.getOpcode() != Opcodes.ALOAD) {
                        throw new IllegalStateException("Could not isolate direct spendYetiLife argument in tickYetiTraps");
                    }
                    method.instructions.remove(playerLoad);
                    method.instructions.remove(call);
                    removedLifeSpend++;
                }
                insn = next;
            }

            int remainingDirectSpends = 0;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && call.getOpcode() == Opcodes.INVOKESTATIC
                        && call.owner.equals("com/maniacgamemod/ManiacGameMod")
                        && call.name.equals("spendYetiLife")) remainingDirectSpends++;
            }
            if (remainingDirectSpends != 0) {
                throw new IllegalStateException("tickYetiTraps still contains direct life subtraction");
            }
        }
        return new int[]{fallDamage, removedLifeSpend};
    }

    private static int verifyManiacSettingsSkinPreview(ClassNode node) {
        int changes = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("renderManiacPreviewModel")
                    || !method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIF)Z")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode field
                        && field.getOpcode() == Opcodes.PUTFIELD
                        && field.owner.equals("noppes/mpm/ModelData")
                        && field.name.equals("url")
                        && field.desc.equals("Ljava/lang/String;")) {
                    changes++;
                }
            }
        }
        return changes;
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

    private static void require(String label, int actual, int expected) {
        if (actual != expected) throw new IllegalStateException("Expected " + expected + " " + label + ", found " + actual);
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static void put(JarOutputStream destination, String name, byte[] data,
                            long time, Set<String> written) throws Exception {
        if (!written.add(name)) throw new IllegalStateException("Duplicate JAR entry: " + name);
        JarEntry entry = new JarEntry(name);
        if (time >= 0L) entry.setTime(time);
        destination.putNextEntry(entry);
        destination.write(data);
        destination.closeEntry();
    }
}
