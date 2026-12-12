package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/** MANIAC 1.0.126: correct exhausted sprint state, stop slow-effect bleed, snow control and menu alignment. */
public final class ManiacJarPatcher126 {
    private static final String READY = "com/maniacgamemod/ManiacGameMod$SetReadyPacket.class";
    private static final String CLIENT_STAMINA = "com/maniacgamemod/client/SurvivorStaminaClientEvents.class";
    private static final String SERVER_STAMINA = "com/maniacgamemod/stamina/SurvivorStaminaServerEvents.class";
    private static final String MENU = "com/maniacgamemod/client/ManiacMenuScreen.class";
    private static final String SETTINGS = "com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String SNOW_OVERLAY = "com/maniacgamemod/client/NewYearSnowOverlay.class";
    private static final String SNOW_SETTINGS = "com/maniacgamemod/client/NewYearSnowSettings.class";
    private static final String PALETTE = "com/maniacgamemod/client/NewYearPalette.class";
    private static final String MODS_TOML = "META-INF/mods.toml";

    private ManiacJarPatcher126() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException(
                "Usage: ManiacJarPatcher126 base.jar compiled-patch.jar output.jar");

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Map<String, byte[]> replacements = new HashMap<>();

        try (JarFile patchJar = new JarFile(patch.toFile())) {
            for (String name : new String[]{SNOW_OVERLAY, SNOW_SETTINGS, PALETTE}) {
                requireClass(patchJar, name, replacements);
            }
        }

        int clientZeroSprintFixes = 0;
        int clientSlowDurationFixes = 0;
        int serverSlowDurationFixes = 0;
        int menuAlignmentFixes = 0;
        int settingsRowFixes = 0;
        int readyVerifierPasses = 0;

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
                    || !meta.contains("version=\"1.0.125\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.125 base JAR.");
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
                            "version=\"1\\.0\\.125\"", "version=\"1.0.126\"")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    case CLIENT_STAMINA -> {
                        StaminaStats stats = transformClientStamina(data);
                        data = stats.bytes;
                        clientZeroSprintFixes += stats.zeroSprint;
                        clientSlowDurationFixes += stats.duration;
                    }
                    case SERVER_STAMINA -> {
                        StaminaStats stats = transformServerStamina(data);
                        data = stats.bytes;
                        serverSlowDurationFixes += stats.duration;
                    }
                    case MENU -> {
                        TransformStats stats = transformMenu(data);
                        data = stats.bytes;
                        menuAlignmentFixes += stats.menuAlignments;
                    }
                    case SETTINGS -> {
                        TransformStats stats = transformSettingsRowCount(data);
                        data = stats.bytes;
                        settingsRowFixes += stats.settingsRows;
                    }
                    case READY -> readyVerifierPasses += verifyReady(data);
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

        require("zero-stamina sprint disable", clientZeroSprintFixes, 1);
        require("client exhausted-slow duration", clientSlowDurationFixes, 1);
        require("server exhausted-slow duration", serverSlowDurationFixes, 1);
        require("main-menu label alignment", menuAlignmentFixes, 1);
        require("third interface settings row", settingsRowFixes, 1);
        require("ready-packet BasicVerifier", readyVerifierPasses, 1);

        try (JarFile result = new JarFile(output.toFile())) {
            for (String required : new String[]{READY, CLIENT_STAMINA, SERVER_STAMINA, MENU,
                    SETTINGS, SNOW_OVERLAY, SNOW_SETTINGS, PALETTE}) {
                if (result.getJarEntry(required) == null) {
                    throw new IllegalStateException("Required JAR entry missing: " + required);
                }
            }
            String resultMeta;
            try (var in = result.getInputStream(result.getJarEntry(MODS_TOML))) {
                resultMeta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!resultMeta.contains("version=\"1.0.126\"")) {
                throw new IllegalStateException("MANIAC metadata did not update to 1.0.126.");
            }
        }

        System.out.println("PASS: MANIAC 1.0.126 patched.");
        System.out.println("Client zero-stamina sprint disable: " + clientZeroSprintFixes);
        System.out.println("Client/server exhausted-slow duration changes: "
                + clientSlowDurationFixes + "/" + serverSlowDurationFixes);
        System.out.println("Main-menu label alignment: " + menuAlignmentFixes);
        System.out.println("Interface settings snow row: " + settingsRowFixes);
        System.out.println("Ready-packet BasicVerifier: " + readyVerifierPasses);
        System.out.println("New classes merged: " + replacements.keySet());
    }

    private static void require(String name, int actual, int expected) {
        if (actual != expected) throw new IllegalStateException(
                "Expected " + expected + " " + name + ", found " + actual);
    }

    private static void requireClass(JarFile jar, String name, Map<String, byte[]> target) throws IOException {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Compiled patch is missing " + name);
        try (var in = jar.getInputStream(entry)) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length < 8 || bytes[0] != (byte)0xCA || bytes[1] != (byte)0xFE
                    || bytes[2] != (byte)0xBA || bytes[3] != (byte)0xBE) {
                throw new IllegalStateException("Invalid class file " + name);
            }
            target.put(name, bytes);
        }
    }

    private record StaminaStats(byte[] bytes, int zeroSprint, int duration) {}
    private record TransformStats(byte[] bytes, int menuAlignments, int settingsRows) {}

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

    private static StaminaStats transformClientStamina(byte[] original) {
        ClassNode node = readNode(original);
        int sprintFixes = 0;
        int durationFixes = 0;
        int tickMethods = 0;

        for (MethodNode method : node.methods) {
            if (method.name.equals("onClientTick")) {
                tickMethods++;
                int sprintCalls = 0;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn instanceof MethodInsnNode call
                            && call.name.equals("m_6858_")
                            && call.desc.equals("(Z)V")) {
                        sprintCalls++;
                        if (sprintCalls == 2) {
                            AbstractInsnNode value = previousOpcode(insn);
                            if (value == null || value.getOpcode() != Opcodes.ICONST_1) {
                                throw new IllegalStateException("The empty-stamina sprint branch is not setSprinting(true).");
                            }
                            method.instructions.set(value, new InsnNode(Opcodes.ICONST_0));
                            sprintFixes++;
                        }
                    }
                    insn = next;
                }
            }

            if (method.name.equals("applyExhaustedSlow")) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn instanceof IntInsnNode value && value.operand == 8) {
                        method.instructions.set(insn, new InsnNode(Opcodes.ICONST_2));
                        durationFixes++;
                    }
                    insn = next;
                }
            }
        }

        if (tickMethods != 1 || sprintFixes != 1 || durationFixes != 1) {
            throw new IllegalStateException("Unexpected client stamina layout: tick=" + tickMethods
                    + ", sprint=" + sprintFixes + ", duration=" + durationFixes);
        }
        return new StaminaStats(writeNode(node), sprintFixes, durationFixes);
    }

    private static StaminaStats transformServerStamina(byte[] original) {
        ClassNode node = readNode(original);
        int durationFixes = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("applyExhaustedSlow")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof IntInsnNode value && value.operand == 8) {
                    method.instructions.set(insn, new InsnNode(Opcodes.ICONST_2));
                    durationFixes++;
                }
                insn = next;
            }
        }
        if (durationFixes != 1) {
            throw new IllegalStateException("Unexpected server exhausted-slow layout: " + durationFixes);
        }
        return new StaminaStats(writeNode(node), 0, durationFixes);
    }

    private static TransformStats transformMenu(byte[] original) {
        ClassNode node = readNode(original);
        int fixes = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("renderStatic")
                    || !method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIFZ)V")) continue;

            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode call)
                        || !call.name.equals("drawCentered")
                        || !call.owner.equals("com/maniacgamemod/client/ManiacMenuScreen")) continue;
                AbstractInsnNode cursor = insn.getPrevious();
                int scanned = 0;
                while (cursor != null && scanned++ < 14) {
                    if (cursor instanceof IntInsnNode value && value.getOpcode() == Opcodes.BIPUSH
                            && value.operand == 78) {
                        value.operand = 83;
                        fixes++;
                        break;
                    }
                    cursor = cursor.getPrevious();
                }
            }
        }
        if (fixes != 1) throw new IllegalStateException(
                "Expected one common menu-label center constant to shift, found " + fixes);
        return new TransformStats(writeNode(node), fixes, 0);
    }

    private static TransformStats transformSettingsRowCount(byte[] original) {
        ClassNode node = readNode(original);
        int fixes = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("contentRowCount") || !method.desc.equals("()I")) continue;
            AbstractInsnNode candidate = null;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() != Opcodes.ICONST_2) continue;
                AbstractInsnNode next = nextOpcode(insn);
                if (next != null && (next.getOpcode() == Opcodes.GOTO || next.getOpcode() == Opcodes.IRETURN)) {
                    candidate = insn;
                }
            }
            if (candidate == null) {
                throw new IllegalStateException("The selected==5 row-count constant was not found.");
            }
            method.instructions.set(candidate, new InsnNode(Opcodes.ICONST_3));
            fixes++;
        }
        if (fixes != 1) throw new IllegalStateException("Expected one interface row-count fix, found " + fixes);
        return new TransformStats(writeNode(node), 0, fixes);
    }

    private static int verifyReady(byte[] original) throws AnalyzerException {
        ClassNode node = readNode(original);
        int verified = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("lambda$handle$1")) continue;
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
            verified++;
        }
        if (verified != 1) throw new IllegalStateException(
                "Expected exactly one ready-packet lambda to verify, found " + verified);
        return 1;
    }

    private static AbstractInsnNode previousOpcode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getNext();
        while (current != null && current.getOpcode() < 0) current = current.getNext();
        return current;
    }
}
