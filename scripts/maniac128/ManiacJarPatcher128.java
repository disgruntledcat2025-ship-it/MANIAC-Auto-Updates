package com.maniacgamemod.tools;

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

/** MANIAC 1.0.128 bytecode patcher. */
public final class ManiacJarPatcher128 {
    private static final String SKIN_SCREEN = "com/maniacgamemod/client/ManiacSkinCatalogScreen.class";
    private static final String SKIN_INTEGRATION = "com/maniacgamemod/client/ManiacSkinIntegration.class";
    private static final String SKIN_HOOKS = "com/maniacgamemod/client/SkinEmptySlotUploadHooks.class";
    private static final String SKIN_VISUALS = "com/maniacgamemod/client/SkinCatalogVisualHooks.class";
    private static final String TITLE_LAYOUT = "com/maniacgamemod/client/VanillaTitleScreenLayout.class";
    private static final String MODS_TOML = "META-INF/mods.toml";

    private ManiacJarPatcher128() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                    "Usage: ManiacJarPatcher128 base.jar compiled-patch.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Map<String, byte[]> replacements = new HashMap<>();

        try (JarFile patchJar = new JarFile(patch.toFile())) {
            for (String name : new String[]{SKIN_HOOKS, SKIN_VISUALS, TITLE_LAYOUT}) {
                requireClass(patchJar, name, replacements);
            }
        }

        int targetSlotSaveFixes = 0;
        int centeredPlusFixes = 0;
        int stablePreviewFixes = 0;

        output.toAbsolutePath().getParent().toFile().mkdirs();
        try (JarFile baseJar = new JarFile(base.toFile());
             JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {

            JarEntry metaEntry = baseJar.getJarEntry(MODS_TOML);
            if (metaEntry == null) throw new IllegalStateException("Base JAR has no mods.toml");
            String meta;
            try (var in = baseJar.getInputStream(metaEntry)) {
                meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("version=\"1.0.127\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.127 base JAR.");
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
                            "version=\"1\\.0\\.127\"", "version=\"1.0.128\"")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    case SKIN_SCREEN -> {
                        TransformStats stats = transformSkinCatalog(data);
                        data = stats.bytes;
                        targetSlotSaveFixes += stats.targetSlot;
                        centeredPlusFixes += stats.centeredPlus;
                    }
                    case SKIN_INTEGRATION -> {
                        TransformStats stats = disableExternalPreviewOverride(data);
                        data = stats.bytes;
                        stablePreviewFixes += stats.preview;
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

        require("empty-slot target save route", targetSlotSaveFixes, 1);
        require("symmetric empty-slot plus icon", centeredPlusFixes, 2);
        require("isolated stable preview path", stablePreviewFixes, 1);

        try (JarFile result = new JarFile(output.toFile())) {
            for (String required : new String[]{SKIN_SCREEN, SKIN_INTEGRATION, SKIN_HOOKS,
                    SKIN_VISUALS, TITLE_LAYOUT}) {
                if (result.getJarEntry(required) == null) {
                    throw new IllegalStateException("Required JAR entry missing: " + required);
                }
            }
            String resultMeta;
            try (var in = result.getInputStream(result.getJarEntry(MODS_TOML))) {
                resultMeta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!resultMeta.contains("version=\"1.0.128\"")) {
                throw new IllegalStateException("MANIAC metadata did not update to 1.0.128.");
            }
        }

        System.out.println("PASS: MANIAC 1.0.128 patched.");
        System.out.println("Save into clicked empty skin slot: " + targetSlotSaveFixes);
        System.out.println("Symmetric plus icon calls: " + centeredPlusFixes);
        System.out.println("TLauncher preview isolation: " + stablePreviewFixes);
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

    private record TransformStats(byte[] bytes, int targetSlot, int centeredPlus, int preview) {}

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

    private static TransformStats transformSkinCatalog(byte[] original) {
        ClassNode node = readNode(original);
        int saveRoute = 0;
        int plus = 0;
        boolean foundCardMethod = false;

        for (MethodNode method : node.methods) {
            // Replace the one order.indexOf("-") invocation wherever it is
            // located; keep the clicked empty slot if the import was opened
            // from a particular card.
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof MethodInsnNode call
                        && call.name.equals("indexOf")
                        && call.desc.equals("(Ljava/lang/Object;)I")
                        && (call.owner.equals("java/util/List") || call.owner.equals("java/util/ArrayList"))) {
                    AbstractInsnNode marker = previousOpcode(insn);
                    if (marker instanceof LdcInsnNode constant && "-".equals(constant.cst)) {
                        call.setOpcode(Opcodes.INVOKESTATIC);
                        call.owner = "com/maniacgamemod/client/SkinEmptySlotUploadHooks";
                        call.name = "chooseOrderIndex";
                        call.desc = "(Ljava/util/List;Ljava/lang/Object;)I";
                        call.itf = false;
                        saveRoute++;
                    }
                }
                insn = next;
            }

            if (method.name.equals("drawSkinCard")) {
                foundCardMethod = true;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn instanceof MethodInsnNode call
                            && call.getOpcode() == Opcodes.INVOKEVIRTUAL
                            && call.owner.equals("net/minecraft/client/gui/GuiGraphics")
                            && call.name.equals("m_280509_")
                            && call.desc.equals("(IIIII)V")) {
                        call.setOpcode(Opcodes.INVOKESTATIC);
                        call.owner = "com/maniacgamemod/client/SkinCatalogVisualHooks";
                        call.name = "drawCenteredPlus";
                        call.desc = "(Lnet/minecraft/client/gui/GuiGraphics;IIIII)V";
                        call.itf = false;
                        plus++;
                    }
                    insn = next;
                }
            }
        }

        if (!foundCardMethod) {
            throw new IllegalStateException("Skin catalog drawSkinCard method was not found.");
        }
        if (saveRoute != 1) {
            throw new IllegalStateException("Expected one order.indexOf(\"-\") call, found " + saveRoute);
        }
        if (plus != 2) {
            throw new IllegalStateException("Expected two plus rectangles in drawSkinCard, found " + plus);
        }

        return new TransformStats(writeNode(node), saveRoute, plus, 0);
    }

    private static AbstractInsnNode previousOpcode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }

    private static TransformStats disableExternalPreviewOverride(byte[] original) {
        ClassNode node = readNode(original);
        int fixes = 0;

        for (MethodNode method : node.methods) {
            if (!method.name.equals("preview")
                    || !method.desc.startsWith("(Lcom/mojang/authlib/GameProfile;Lnet/minecraft/resources/ResourceLocation;Ljava/lang/String;)")
                    || !method.desc.endsWith(")Lcom/maniacgamemod/client/ManiacSkinIntegration$SkinOverride;")) {
                continue;
            }

            method.instructions.clear();
            method.tryCatchBlocks.clear();
            if (method.localVariables != null) method.localVariables.clear();
            method.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
            method.instructions.add(new InsnNode(Opcodes.ARETURN));
            method.maxStack = 1;
            method.maxLocals = 3;
            fixes++;
        }

        if (fixes != 1) {
            throw new IllegalStateException("Expected one TLSkinCape preview override method, found " + fixes);
        }
        return new TransformStats(writeNode(node), 0, 0, fixes);
    }
}
