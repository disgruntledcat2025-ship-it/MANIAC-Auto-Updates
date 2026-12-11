package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher122 {
    private static final String MOD_CLASS = "com/maniacgamemod/ManiacGameMod.class";
    private static final String HOOKS = "com/maniacgamemod/RoundIntegrityHooks.class";
    private static final String MODS_TOML = "META-INF/mods.toml";

    private ManiacJarPatcher122() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: ManiacJarPatcher122 base.jar compiled-hook.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);

        byte[] hookClass;
        try (JarFile patchJar = new JarFile(patch.toFile())) {
            JarEntry entry = patchJar.getJarEntry(HOOKS);
            if (entry == null) throw new IllegalStateException("Compiled RoundIntegrityHooks.class is missing.");
            try (var in = patchJar.getInputStream(entry)) {
                hookClass = in.readAllBytes();
            }
            if (hookClass.length < 8 || hookClass[0] != (byte)0xCA || hookClass[1] != (byte)0xFE
                    || hookClass[2] != (byte)0xBA || hookClass[3] != (byte)0xBE) {
                throw new IllegalStateException("Invalid compiled RoundIntegrityHooks.class.");
            }
        }

        int[] transformed = new int[2]; // reconcile call, disable broken Yeti item-grant method

        output.toAbsolutePath().getParent().toFile().mkdirs();
        try (JarFile baseJar = new JarFile(base.toFile());
             JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {

            JarEntry metaEntry = baseJar.getJarEntry(MODS_TOML);
            if (metaEntry == null) throw new IllegalStateException("Base JAR has no mods.toml.");
            String metadata;
            try (var in = baseJar.getInputStream(metaEntry)) {
                metadata = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!metadata.contains("modId=\"maniacgamemod\"") || !metadata.contains("version=\"1.0.121\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.121 base JAR.");
            }

            var entries = baseJar.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                if (name.equals(HOOKS)) continue;

                byte[] data;
                try (var in = baseJar.getInputStream(old)) {
                    data = in.readAllBytes();
                }

                if (name.equals(MODS_TOML)) {
                    String updated = metadata.replaceFirst("version=\"1\\.0\\.121\"", "version=\"1.0.122\"");
                    data = updated.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if (name.equals(MOD_CLASS)) {
                    TransformResult result = transformManiacGameMod(data);
                    data = result.bytes;
                    transformed[0] += result.reconcileHooks;
                    transformed[1] += result.yetiLoadoutDisabled;
                }

                JarEntry next = new JarEntry(name);
                next.setTime(old.getTime());
                out.putNextEntry(next);
                out.write(data);
                out.closeEntry();
            }

            JarEntry hookEntry = new JarEntry(HOOKS);
            out.putNextEntry(hookEntry);
            out.write(hookClass);
            out.closeEntry();
        }

        if (transformed[0] != 1) {
            throw new IllegalStateException("Expected exactly one round reconciliation hook, found " + transformed[0]);
        }
        if (transformed[1] != 1) {
            throw new IllegalStateException("Expected the broken Yeti item loadout to be disabled exactly once, found " + transformed[1]);
        }

        try (JarFile result = new JarFile(output.toFile());
             JarFile baseJar = new JarFile(base.toFile())) {
            if (result.getEntry(HOOKS) == null || result.getEntry(MOD_CLASS) == null) {
                throw new IllegalStateException("Required output classes are missing.");
            }
            if (!setOf(result).equals(setOf(baseJar))) {
                throw new IllegalStateException("JAR entry list changed unexpectedly.");
            }
            String metadata;
            try (var in = result.getInputStream(result.getEntry(MODS_TOML))) {
                metadata = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!metadata.contains("version=\"1.0.122\"")) {
                throw new IllegalStateException("Forge mod metadata did not update to 1.0.122.");
            }
            for (String name : setOf(baseJar)) {
                if (name.equals(MOD_CLASS) || name.equals(HOOKS) || name.equals(MODS_TOML)) continue;
                byte[] before = read(baseJar, name);
                byte[] after = read(result, name);
                if (!java.util.Arrays.equals(before, after)) {
                    throw new IllegalStateException("Unexpected change outside the round-fix classes: " + name);
                }
            }
            byte[] outputMod = read(result, MOD_CLASS);
            if (containsYetiHoverNameCall(outputMod)) {
                throw new IllegalStateException("The broken Yeti loadout method still contains the failing ItemStack call.");
            }
        }

        System.out.println("PASS: MANIAC 1.0.122 JAR assembled and verified.");
        System.out.println("Round reconciliation hooks: " + transformed[0]);
        System.out.println("Broken Yeti loadout methods disabled: " + transformed[1]);
    }

    private record TransformResult(byte[] bytes, int reconcileHooks, int yetiLoadoutDisabled) {}

    private static TransformResult transformManiacGameMod(byte[] original) {
        ClassReader reader = new ClassReader(original);
        ClassNode node = new ClassNode(Opcodes.ASM9);
        reader.accept(node, ClassReader.EXPAND_FRAMES);

        int reconcileCount = 0;
        int yetiDisabled = 0;

        for (MethodNode method : node.methods) {
            if (method.name.equals("giveYetiEquipment")
                    && method.desc.equals("(Lnet/minecraft/server/level/ServerPlayer;)V")) {
                boolean hasBrokenNameCall = false;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode call
                            && call.owner.equals("net/minecraft/world/item/ItemStack")
                            && call.name.equals("m_41714_")
                            && call.desc.equals("(Lnet/minecraft/network/chat/Component;)V")) {
                        hasBrokenNameCall = true;
                    }
                }
                if (!hasBrokenNameCall) {
                    throw new IllegalStateException("Expected the crash-report ItemStack.m_41714_(Component):void call in giveYetiEquipment.");
                }

                // This item handout is intentionally suppressed as a safe fallback:
                // the current server ABI cannot execute the Yeti loadout method safely.
                method.instructions.clear();
                method.tryCatchBlocks.clear();
                if (method.localVariables != null) method.localVariables.clear();
                method.instructions.add(new InsnNode(Opcodes.RETURN));
                method.maxStack = 0;
                method.maxLocals = 1;
                yetiDisabled++;
            }

            if (method.name.equals("startRound")
                    && method.desc.equals("(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;I)V")) {
                boolean hooked = false;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (!(insn instanceof MethodInsnNode call)) continue;
                    if (call.owner.equals("com/maniacgamemod/ManiacGameMod")
                            && call.name.equals("startPreRound")
                            && call.desc.equals("(Lnet/minecraft/server/MinecraftServer;Ljava/util/List;I)V")) {
                        InsnList reconcile = new InsnList();
                        reconcile.add(new VarInsnNode(Opcodes.ALOAD, 0));
                        reconcile.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                                "com/maniacgamemod/RoundIntegrityHooks",
                                "reconcileRoundParticipants",
                                "(Lnet/minecraft/server/MinecraftServer;)V",
                                false));
                        method.instructions.insertBefore(call, reconcile);
                        reconcileCount++;
                        hooked = true;
                        break;
                    }
                }
                if (!hooked) {
                    throw new IllegalStateException("Could not find the startPreRound call inside startRound.");
                }
            }
        }

        if (reconcileCount == 0 && yetiDisabled == 0) {
            return new TransformResult(original, 0, 0);
        }
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return new TransformResult(writer.toByteArray(), reconcileCount, yetiDisabled);
    }

    private static boolean containsYetiHoverNameCall(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode(Opcodes.ASM9);
        reader.accept(node, 0);
        for (MethodNode method : node.methods) {
            if (!method.name.equals("giveYetiEquipment")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && call.owner.equals("net/minecraft/world/item/ItemStack")
                        && call.name.equals("m_41714_")
                        && call.desc.equals("(Lnet/minecraft/network/chat/Component;)V")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        try (var in = jar.getInputStream(jar.getEntry(name))) {
            return in.readAllBytes();
        }
    }

    private static java.util.Set<String> setOf(JarFile jar) {
        java.util.Set<String> names = new java.util.HashSet<>();
        var entries = jar.entries();
        while (entries.hasMoreElements()) names.add(entries.nextElement().getName());
        return names;
    }
}
