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

/** Merges only the compiled overlay/hooks and applies small entry/call-site hooks to MANIAC 1.0.120. */
public final class ManiacJarPatcher {
    private static final String MOD_CLASS = "com/maniacgamemod/ManiacGameMod.class";
    private static final String HOOKS = "com/maniacgamemod/RoundIntegrityHooks.class";
    private static final String OVERLAY = "com/maniacgamemod/client/ManualRoleOverlay.class";
    private static final String OVERLAY_LAYOUT = "com/maniacgamemod/client/ManualRoleOverlay$RosterLayout.class";
    private static final String MODS_TOML = "META-INF/mods.toml";

    private ManiacJarPatcher() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: ManiacJarPatcher base.jar compiled-patch.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);

        Map<String, byte[]> replacements = new HashMap<>();
        try (JarFile patchJar = new JarFile(patch.toFile())) {
            requirePatchClass(patchJar, HOOKS, replacements);
            requirePatchClass(patchJar, OVERLAY, replacements);
            requirePatchClass(patchJar, OVERLAY_LAYOUT, replacements);
        }

        int[] transformed = new int[4]; // startRound hooks, roulette begin/tick guards, grounded icicle guard
        output.toAbsolutePath().getParent().toFile().mkdirs();

        try (JarFile baseJar = new JarFile(base.toFile());
             JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {

            JarEntry modsEntry = baseJar.getJarEntry(MODS_TOML);
            if (modsEntry == null) throw new IllegalStateException("Base JAR has no mods.toml");
            String meta;
            try (var in = baseJar.getInputStream(modsEntry)) {
                meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!meta.contains("modId=\"maniacgamemod\"") || !meta.contains("version=\"1.0.120\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.120 base JAR.");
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

                if (name.equals(MODS_TOML)) {
                    String updated = meta.replaceFirst("version=\"1\\.0\\.120\"", "version=\"1.0.121\"");
                    data = updated.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if (name.endsWith(".class")) {
                    TransformResult result = transformClass(name, data);
                    data = result.bytes;
                    transformed[0] += result.startRoundHooks;
                    transformed[1] += result.safeBeginCalls;
                    transformed[2] += result.safeTickCalls;
                    transformed[3] += result.groundedIcicleChecks;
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

        if (transformed[0] != 1) {
            throw new IllegalStateException("Expected one startRound hook, found " + transformed[0]);
        }
        if (transformed[1] < 2) {
            throw new IllegalStateException("Expected at least two safe beginRoleRoulette call sites, found " + transformed[1]);
        }
        if (transformed[2] < 1) {
            throw new IllegalStateException("Expected at least one safe tickRoleRoulette call site, found " + transformed[2]);
        }
        if (transformed[3] != 1) {
            throw new IllegalStateException("Expected exactly one grounded-only icicle trigger hook, found " + transformed[3]);
        }

        try (JarFile result = new JarFile(output.toFile())) {
            if (result.getJarEntry(HOOKS) == null ||
                result.getJarEntry(OVERLAY) == null ||
                result.getJarEntry(OVERLAY_LAYOUT) == null) {
                throw new IllegalStateException("Required new classes missing from output JAR.");
            }
            if (result.getJarEntry(MOD_CLASS) == null) {
                throw new IllegalStateException("ManiacGameMod class missing from output JAR.");
            }
            String resultMeta;
            try (var in = result.getInputStream(result.getJarEntry(MODS_TOML))) {
                resultMeta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!resultMeta.contains("version=\"1.0.121\"")) {
                throw new IllegalStateException("Forge mod version did not update to 1.0.121.");
            }
        }

        System.out.println("PASS: MANIAC 1.0.121 JAR patch assembled.");
        System.out.println("startRound hooks: " + transformed[0]);
        System.out.println("safe roulette begin call sites: " + transformed[1]);
        System.out.println("safe roulette tick call sites: " + transformed[2]);
        System.out.println("grounded-only icicle trigger hooks: " + transformed[3]);
    }

    private static void requirePatchClass(JarFile patchJar, String name, Map<String, byte[]> target) throws IOException {
        JarEntry entry = patchJar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Compiled patch is missing " + name);
        try (var in = patchJar.getInputStream(entry)) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length < 8 || bytes[0] != (byte)0xCA || bytes[1] != (byte)0xFE ||
                bytes[2] != (byte)0xBA || bytes[3] != (byte)0xBE) {
                throw new IllegalStateException("Invalid class file " + name);
            }
            target.put(name, bytes);
        }
    }

    private record TransformResult(byte[] bytes, int startRoundHooks, int safeBeginCalls, int safeTickCalls, int groundedIcicleChecks) {}

    private static TransformResult transformClass(String entryName, byte[] original) {
        ClassReader reader = new ClassReader(original);
        ClassNode node = new ClassNode(Opcodes.ASM9);
        reader.accept(node, ClassReader.EXPAND_FRAMES);

        int beginCount = 0;
        int tickCount = 0;
        int startHookCount = 0;
        int groundedIcicleChecks = 0;

        for (MethodNode method : node.methods) {
            if (node.name.equals("com/maniacgamemod/block/IcicleTrapBlock")
                    && method.name.equals("m_7892_")
                    && method.desc.equals("(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/Entity;)V")) {
                boolean replaced = false;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (!(insn instanceof MethodInsnNode call)) continue;
                    if (call.owner.equals("com/maniacgamemod/block/IcicleTrapBlock")
                            && call.name.equals("isSurvivor")
                            && call.desc.equals("(Lnet/minecraft/server/level/ServerPlayer;)Z")) {
                        call.owner = "com/maniacgamemod/RoundIntegrityHooks";
                        call.name = "isGroundedSurvivor";
                        call.setOpcode(Opcodes.INVOKESTATIC);
                        replaced = true;
                        groundedIcicleChecks++;
                        break;
                    }
                }
                if (!replaced) {
                    throw new IllegalStateException("IcicleTrapBlock collision method did not contain its survivor predicate.");
                }
            }

            if (node.name.equals("com/maniacgamemod/ManiacGameMod")
                    && method.name.equals("startRound")
                    && method.desc.equals("(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;I)V")) {
                InsnList prefix = new InsnList();
                prefix.add(new VarInsnNode(Opcodes.ALOAD, 0));
                prefix.add(new VarInsnNode(Opcodes.ALOAD, 1));
                prefix.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/maniacgamemod/RoundIntegrityHooks",
                        "prepareManualRound",
                        "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;)V",
                        false));
                method.instructions.insert(prefix);
                startHookCount++;
            }

            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode call) || !call.owner.equals("com/maniacgamemod/ManiacGameMod")) continue;

                if (call.name.equals("beginRoleRoulette")
                        && call.desc.equals("(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;I)V")) {
                    call.owner = "com/maniacgamemod/RoundIntegrityHooks";
                    call.name = "safeBeginRoleRoulette";
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    beginCount++;
                } else if (call.name.equals("tickRoleRoulette")
                        && call.desc.equals("(Lnet/minecraft/server/MinecraftServer;)V")) {
                    call.owner = "com/maniacgamemod/RoundIntegrityHooks";
                    call.name = "safeTickRoleRoulette";
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    tickCount++;
                }
            }
        }

        if (startHookCount == 0 && beginCount == 0 && tickCount == 0 && groundedIcicleChecks == 0) {
            return new TransformResult(original, 0, 0, 0, 0);
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return new TransformResult(writer.toByteArray(), startHookCount, beginCount, tickCount, groundedIcicleChecks);
    }
}
