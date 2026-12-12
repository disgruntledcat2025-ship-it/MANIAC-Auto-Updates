package com.nikita.maniaclives.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/** Maniac Lives 1.2.73: global icy NEW YEAR palette for skill tree/quests and flashlight model. */
public final class LivesJarPatcher1273 {
    private static final String SKILL_TREE = "com/nikita/maniaclives/SkillTreeScreen.class";
    private static final String THEME_BRIDGE = "com/nikita/maniaclives/client/ManiacLivesThemeBridge.class";
    private static final String MODS_TOML = "META-INF/mods.toml";

    private LivesJarPatcher1273() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: LivesJarPatcher1273 base.jar compiled-patch.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Map<String, byte[]> replacements = new HashMap<>();

        try (JarFile patchJar = new JarFile(patch.toFile())) {
            requireClass(patchJar, THEME_BRIDGE, replacements);
        }

        int applyThemeHooks = 0;
        int mappedColorArgs = 0;
        int mappedTextCalls = 0;

        output.toAbsolutePath().getParent().toFile().mkdirs();
        try (JarFile baseJar = new JarFile(base.toFile());
             JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry = baseJar.getJarEntry(MODS_TOML);
            if (metaEntry == null) throw new IllegalStateException("Base JAR has no mods.toml");
            String meta;
            try (var in = baseJar.getInputStream(metaEntry)) {
                meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!meta.contains("modId=\"maniaclives\"")
                    || !meta.contains("version=\"1.2.72\"")) {
                throw new IllegalStateException("Expected exact Maniac Lives 1.2.72 base JAR.");
            }

            var entries = baseJar.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                if (replacements.containsKey(name)) continue;

                byte[] data;
                try (var in = baseJar.getInputStream(old)) {
                    data = in.readAllBytes();
                }

                switch (name) {
                    case MODS_TOML -> data = meta.replaceFirst(
                            "version=\"1\\.2\\.72\"", "version=\"1.2.73\"")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    case SKILL_TREE -> {
                        TransformStats stats = transformSkillTree(data);
                        data = stats.bytes;
                        applyThemeHooks += stats.applyHooks;
                        mappedColorArgs += stats.colorArgs;
                        mappedTextCalls += stats.textCalls;
                    }
                    default -> { }
                }

                JarEntry next = new JarEntry(name);
                next.setTime(old.getTime());
                out.putNextEntry(next);
                out.write(data);
                out.closeEntry();
            }

            for (Map.Entry<String, byte[]> entry : replacements.entrySet()) {
                JarEntry next = new JarEntry(entry.getKey());
                out.putNextEntry(next);
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        require("post-accent theme hook", applyThemeHooks, 1);
        require("skill-tree/quest color argument maps", mappedColorArgs, 19);
        if (mappedTextCalls < 4) {
            throw new IllegalStateException("Expected several themed skill-tree/quest text calls, found " + mappedTextCalls);
        }

        try (JarFile result = new JarFile(output.toFile())) {
            for (String required : new String[]{SKILL_TREE, THEME_BRIDGE,
                    "com/nikita/maniaclives/client/SurvivorHotbarWraparound.class",
                    "assets/maniaclives/models/item/flashlight.json",
                    "assets/maniaclives/textures/item/flashlight.png"}) {
                if (result.getJarEntry(required) == null) {
                    throw new IllegalStateException("Required JAR entry missing: " + required);
                }
            }
            String resultMeta;
            try (var in = result.getInputStream(result.getJarEntry(MODS_TOML))) {
                resultMeta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!resultMeta.contains("version=\"1.2.73\"")) {
                throw new IllegalStateException("Maniac Lives metadata did not update to 1.2.73.");
            }
        }

        System.out.println("PASS: Maniac Lives 1.2.73 patched.");
        System.out.println("Skill tree/quest theme apply hooks: " + applyThemeHooks);
        System.out.println("Color argument maps: " + mappedColorArgs);
        System.out.println("Themed skill-tree/quest text draw calls: " + mappedTextCalls);
        System.out.println("New classes merged: " + replacements.keySet());
    }

    private static void require(String name, int actual, int expected) {
        if (actual != expected) {
            throw new IllegalStateException("Expected " + expected + " " + name + ", found " + actual);
        }
    }

    private static void requireClass(JarFile jar, String name, Map<String, byte[]> target) throws IOException {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Compiled patch is missing " + name);
        try (var in = jar.getInputStream(entry)) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length < 8 || bytes[0] != (byte) 0xCA || bytes[1] != (byte) 0xFE
                    || bytes[2] != (byte) 0xBA || bytes[3] != (byte) 0xBE) {
                throw new IllegalStateException("Invalid class file " + name);
            }
            target.put(name, bytes);
        }
    }

    private record TransformStats(byte[] bytes, int applyHooks,
                                  int colorArgs, int textCalls) {}

    private static ClassNode readNode(byte[] original) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(original).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeNode(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static int mapTextCalls(MethodNode method) {
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
            AbstractInsnNode next = insn.getNext();
            if (insn instanceof MethodInsnNode call
                    && call.getOpcode() == Opcodes.INVOKEVIRTUAL
                    && call.owner.equals("net/minecraft/client/gui/GuiGraphics")
                    && call.name.equals("m_280137_")
                    && call.desc.endsWith("III)V")) {
                method.instructions.insertBefore(call, new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/nikita/maniaclives/client/ManiacLivesThemeBridge",
                        "mapColor", "(I)I", false));
                count++;
            }
            insn = next;
        }
        return count;
    }

    private static void mapLocal(MethodNode method, int local) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ILOAD, local));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                "com/nikita/maniaclives/client/ManiacLivesThemeBridge",
                "mapColor", "(I)I", false));
        code.add(new VarInsnNode(Opcodes.ISTORE, local));
        method.instructions.insert(code);
    }

    private static TransformStats transformSkillTree(byte[] original) {
        ClassNode node = readNode(original);
        int applyHooks = 0;
        int colorArgs = 0;
        int textCalls = 0;

        for (MethodNode method : node.methods) {
            switch (method.name) {
                case "m_88315_" -> {
                    if (!method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIF)V")) continue;

                    // The skill tree computes accent and lineAccent immediately
                    // before painting. Apply the global theme after lineAccent.
                    for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                        AbstractInsnNode next = insn.getNext();
                        if (insn instanceof FieldInsnNode field
                                && field.getOpcode() == Opcodes.PUTFIELD
                                && field.owner.equals(node.name)
                                && field.name.equals("lineAccent")
                                && field.desc.equals("I")) {
                            InsnList apply = new InsnList();
                            apply.add(new VarInsnNode(Opcodes.ALOAD, 0));
                            apply.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                                    "com/nikita/maniaclives/client/ManiacLivesThemeBridge",
                                    "apply", "(Ljava/lang/Object;)V", false));
                            method.instructions.insert(insn, apply);
                            applyHooks++;
                        }

                        if (insn instanceof MethodInsnNode call
                                && call.getOpcode() == Opcodes.INVOKEVIRTUAL
                                && call.owner.equals("net/minecraft/client/gui/GuiGraphics")
                                && call.name.equals("m_280137_")
                                && call.desc.endsWith("III)V")) {
                            method.instructions.insertBefore(call, new MethodInsnNode(Opcodes.INVOKESTATIC,
                                    "com/nikita/maniaclives/client/ManiacLivesThemeBridge",
                                    "mapColor", "(I)I", false));
                            textCalls++;
                        }
                        insn = next;
                    }
                }
                case "renderUpgrades", "renderQuests" -> {
                    // Direct labels use GuiGraphics.drawString. Colors passed
                    // into child helpers are mapped by those helpers below.
                    textCalls += mapTextCalls(method);
                }
                case "drawDiagonalProgressBranch" -> {
                    mapLocal(method, 5);
                    colorArgs++;
                }
                case "drawProgressBranch" -> {
                    mapLocal(method, 6);
                    colorArgs++;
                }
                case "node" -> {
                    mapLocal(method, 5);
                    colorArgs++;
                }
                case "nodeFade" -> {
                    mapLocal(method, 5);
                    colorArgs++;
                }
                case "animatedNode" -> {
                    mapLocal(method, 6);
                    colorArgs++;
                }
                case "branchCaption" -> {
                    mapLocal(method, 6);
                    colorArgs++;
                }
                case "drawCenteredWrapped" -> {
                    mapLocal(method, 7);
                    colorArgs++;
                }
                case "drawButton" -> {
                    mapLocal(method, 9);
                    mapLocal(method, 10);
                    colorArgs += 2;
                }
                case "lineGrow" -> {
                    mapLocal(method, 5);
                    colorArgs++;
                }
                case "line" -> {
                    mapLocal(method, 5);
                    colorArgs++;
                }
                case "rounded" -> {
                    mapLocal(method, 6);
                    colorArgs++;
                }
                case "pill" -> {
                    mapLocal(method, 5);
                    mapLocal(method, 6);
                    colorArgs += 2;
                }
                case "withAlpha" -> {
                    mapLocal(method, 0);
                    colorArgs++;
                }
                default -> { }
            }
        }

        return new TransformStats(writeNode(node), applyHooks, colorArgs, textCalls);
    }
}
