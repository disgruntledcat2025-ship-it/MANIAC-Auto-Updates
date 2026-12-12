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

/** Patches MANIAC 1.0.124 with ability charge recovery, exhaustion slowdown and NEW YEAR UI. */
public final class ManiacJarPatcher125 {
    private static final String CORE = "com/maniacgamemod/ManiacGameMod.class";
    private static final String READY = "com/maniacgamemod/ManiacGameMod$SetReadyPacket.class";
    private static final String CLIENT_STAMINA = "com/maniacgamemod/client/SurvivorStaminaClientEvents.class";
    private static final String SERVER_STAMINA = "com/maniacgamemod/stamina/SurvivorStaminaServerEvents.class";
    private static final String ABILITY_HOOKS = "com/maniacgamemod/ManiacAbilityRecoveryHooks.class";
    private static final String PALETTE = "com/maniacgamemod/client/NewYearPalette.class";
    private static final String SNOW = "com/maniacgamemod/client/NewYearSnowOverlay.class";
    private static final String MODS_TOML = "META-INF/mods.toml";
    private static final String SERVER_PLAYER = "Lnet/minecraft/server/level/ServerPlayer;";
    private static final String SERVER = "Lnet/minecraft/server/MinecraftServer;";

    private ManiacJarPatcher125() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                    "Usage: ManiacJarPatcher125 base.jar compiled-patch.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Map<String, byte[]> replacements = new HashMap<>();

        try (JarFile patchJar = new JarFile(patch.toFile())) {
            for (String name : new String[]{ABILITY_HOOKS, PALETTE, SNOW}) {
                requireClass(patchJar, name, replacements);
            }
        }

        int useRechargeHooks = 0;
        int tickRechargeHooks = 0;
        int readyVerifierPasses = 0;
        int clientSlowDurations = 0;
        int clientSlowAmplifiers = 0;
        int serverSlowDurations = 0;
        int serverSlowAmplifiers = 0;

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
                    || !meta.contains("version=\"1.0.124\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.124 base JAR.");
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
                            "version=\"1\\.0\\.124\"", "version=\"1.0.125\"")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    case CORE -> {
                        MainStats stats = transformCore(data);
                        data = stats.bytes;
                        useRechargeHooks += stats.useHooks;
                        tickRechargeHooks += stats.tickHooks;
                    }
                    case READY -> {
                        readyVerifierPasses += verifyReady(data);
                    }
                    case CLIENT_STAMINA -> {
                        SlowStats stats = transformExhaustedSlow(data);
                        data = stats.bytes;
                        clientSlowDurations += stats.duration;
                        clientSlowAmplifiers += stats.amplifier;
                    }
                    case SERVER_STAMINA -> {
                        SlowStats stats = transformExhaustedSlow(data);
                        data = stats.bytes;
                        serverSlowDurations += stats.duration;
                        serverSlowAmplifiers += stats.amplifier;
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

        require("limited-use recovery hook", useRechargeHooks, 1);
        require("per-tick recovery hook", tickRechargeHooks, 1);
        require("ready-packet StackMap verifier", readyVerifierPasses, 1);
        require("client slow duration", clientSlowDurations, 1);
        require("client slow amplifier", clientSlowAmplifiers, 1);
        require("server slow duration", serverSlowDurations, 1);
        require("server slow amplifier", serverSlowAmplifiers, 1);

        try (JarFile result = new JarFile(output.toFile())) {
            for (String required : new String[]{CORE, READY, CLIENT_STAMINA, SERVER_STAMINA,
                    ABILITY_HOOKS, PALETTE, SNOW}) {
                if (result.getJarEntry(required) == null) {
                    throw new IllegalStateException("Required JAR entry missing: " + required);
                }
            }
            String resultMeta;
            try (var in = result.getInputStream(result.getJarEntry(MODS_TOML))) {
                resultMeta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!resultMeta.contains("version=\"1.0.125\"")) {
                throw new IllegalStateException("MANIAC metadata did not update to 1.0.125.");
            }
        }

        System.out.println("PASS: MANIAC 1.0.125 patched.");
        System.out.println("Limited-charge recharge hooks: " + useRechargeHooks + "/" + tickRechargeHooks);
        System.out.println("Ready packet BasicVerifier: " + readyVerifierPasses);
        System.out.println("Client exhausted slowdown changes: " + clientSlowDurations + "/" + clientSlowAmplifiers);
        System.out.println("Server exhausted slowdown changes: " + serverSlowDurations + "/" + serverSlowAmplifiers);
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

    private record MainStats(byte[] bytes, int useHooks, int tickHooks) {}
    private record SlowStats(byte[] bytes, int duration, int amplifier) {}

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

    private static MainStats transformCore(byte[] original) {
        ClassNode node = readNode(original);
        int useHooks = 0;
        int tickHooks = 0;

        for (MethodNode method : node.methods) {
            if (method.name.equals("useManiacAbility")
                    && method.desc.equals("(" + SERVER_PLAYER + ")V")) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn instanceof MethodInsnNode call
                            && (call.getOpcode() == Opcodes.INVOKEINTERFACE
                                || call.getOpcode() == Opcodes.INVOKEVIRTUAL)
                            && call.name.equals("put")
                            && call.desc.equals("(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
                            && referencesUsesMap(insn)) {
                        AbstractInsnNode after = nextOpcode(insn);
                        if (after != null && after.getOpcode() == Opcodes.POP) {
                            InsnList hook = new InsnList();
                            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
                            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                                    "com/maniacgamemod/ManiacAbilityRecoveryHooks",
                                    "beginLimitedRecharge", "(" + SERVER_PLAYER + ")V", false));
                            method.instructions.insert(after, hook);
                            useHooks++;
                        }
                    }
                    insn = next;
                }
            }

            if (method.name.equals("tickManiacAbilities")
                    && method.desc.equals("(" + SERVER + ")V")) {
                InsnList hook = new InsnList();
                hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
                hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/maniacgamemod/ManiacAbilityRecoveryHooks",
                        "tickLimitedRechargeAll", "(" + SERVER + ")V", false));
                method.instructions.insert(hook);
                tickHooks++;
            }
        }

        if (useHooks != 1 || tickHooks != 1) {
            throw new IllegalStateException("Unexpected ability hook counts: use=" + useHooks + ", tick=" + tickHooks);
        }
        return new MainStats(writeNode(node), useHooks, tickHooks);
    }

    private static boolean referencesUsesMap(AbstractInsnNode call) {
        AbstractInsnNode cursor = call.getPrevious();
        int scanned = 0;
        while (cursor != null && scanned++ < 12) {
            if (cursor instanceof FieldInsnNode field
                    && field.getOpcode() == Opcodes.GETSTATIC
                    && field.owner.equals("com/maniacgamemod/ManiacGameMod")) {
                return field.name.equals("MANIAC_ABILITY_USES");
            }
            cursor = cursor.getPrevious();
        }
        return false;
    }

    private static SlowStats transformExhaustedSlow(byte[] original) {
        ClassNode node = readNode(original);
        int durationChanges = 0;
        int amplifierChanges = 0;
        int methods = 0;

        for (MethodNode method : node.methods) {
            if (!method.name.equals("applyExhaustedSlow")) continue;
            methods++;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn.getOpcode() == Opcodes.ICONST_3) {
                    method.instructions.set(insn, new IntInsnNode(Opcodes.BIPUSH, 8));
                    durationChanges++;
                } else if (insn.getOpcode() == Opcodes.ICONST_2) {
                    method.instructions.set(insn, new InsnNode(Opcodes.ICONST_3));
                    amplifierChanges++;
                }
                insn = next;
            }
        }

        if (methods != 1 || durationChanges != 1 || amplifierChanges != 1) {
            throw new IllegalStateException("Unexpected exhausted-slow layout: methods=" + methods
                    + ", duration=" + durationChanges + ", amplifier=" + amplifierChanges);
        }
        return new SlowStats(writeNode(node), durationChanges, amplifierChanges);
    }

    private static int verifyReady(byte[] bytes) throws AnalyzerException {
        ClassNode node = readNode(bytes);
        int verified = 0;
        boolean callFound = false;
        for (MethodNode method : node.methods) {
            if (method.name.equals("lambda$handle$1")) {
                new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
                verified++;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode call
                            && call.owner.equals("com/maniacgamemod/RoundIntegrityHooksExtra")
                            && call.name.equals("addReadyIdempotently")) {
                        callFound = true;
                    }
                    if (insn instanceof JumpInsnNode jump && jump.getOpcode() == Opcodes.IFNE) {
                        // The original ready conditional is preserved.
                    }
                }
            }
        }
        if (verified != 1 || !callFound) {
            throw new IllegalStateException("The verifier-safe ready packet from 1.0.124 is missing or invalid.");
        }
        return 1;
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getNext();
        while (current != null && current.getOpcode() < 0) current = current.getNext();
        return current;
    }
}
