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

/**
 * Builds MANIAC 1.0.122 on the exact 1.0.121 base.
 * Only the role/teleport hook, icicle block and the relevant MANIAC method
 * call sites are changed; every other base JAR entry is copied unchanged.
 */
public final class ManiacJarPatcher {
    private static final String MOD_CLASS = "com/maniacgamemod/ManiacGameMod.class";
    private static final String HOOKS = "com/maniacgamemod/RoundIntegrityHooks.class";
    private static final String ICICLE = "com/maniacgamemod/block/IcicleTrapBlock.class";
    private static final String MODS_TOML = "META-INF/mods.toml";
    private static final String ITEM_STACK = "net/minecraft/world/item/ItemStack";
    private static final String COMPONENT_DESC = "(Lnet/minecraft/network/chat/Component;)V";

    private ManiacJarPatcher() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                    "Usage: ManiacJarPatcher base.jar compiled-patch.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);

        Map<String, byte[]> replacements = new HashMap<>();
        try (JarFile patchJar = new JarFile(patch.toFile())) {
            requirePatchClass(patchJar, HOOKS, replacements);
            requirePatchClass(patchJar, ICICLE, replacements);
        }

        int hoverNameCalls = 0;
        int roundReconcileCalls = 0;
        output.toAbsolutePath().getParent().toFile().mkdirs();

        try (JarFile baseJar = new JarFile(base.toFile());
             JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {

            JarEntry modsEntry = baseJar.getJarEntry(MODS_TOML);
            if (modsEntry == null) throw new IllegalStateException("Base JAR has no mods.toml");
            String meta;
            try (var in = baseJar.getInputStream(modsEntry)) {
                meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("version=\"1.0.121\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.121 base JAR.");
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
                    String updated = meta.replaceFirst(
                            "version=\"1\\.0\\.121\"", "version=\"1.0.122\"");
                    data = updated.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if (name.equals(MOD_CLASS)) {
                    TransformResult result = transformMainClass(data);
                    data = result.bytes;
                    hoverNameCalls = result.hoverNameCalls;
                    roundReconcileCalls = result.roundReconcileCalls;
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

        if (hoverNameCalls < 2) {
            throw new IllegalStateException(
                    "Expected at least two ItemStack display-name calls to be made safe, found "
                            + hoverNameCalls);
        }
        if (roundReconcileCalls < 1) {
            throw new IllegalStateException(
                    "Expected startRound completion reconciliation, found " + roundReconcileCalls);
        }

        try (JarFile result = new JarFile(output.toFile())) {
            for (String required : new String[]{HOOKS, ICICLE, MOD_CLASS}) {
                if (result.getJarEntry(required) == null) {
                    throw new IllegalStateException("Required JAR entry missing: " + required);
                }
            }

            String resultMeta;
            try (var in = result.getInputStream(result.getJarEntry(MODS_TOML))) {
                resultMeta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!resultMeta.contains("version=\"1.0.122\"")) {
                throw new IllegalStateException("Forge mod version did not update to 1.0.122.");
            }

            byte[] mainBytes;
            try (var in = result.getInputStream(result.getJarEntry(MOD_CLASS))) {
                mainBytes = in.readAllBytes();
            }
            verifyNoUnsafeHoverNameCalls(mainBytes);
        }

        System.out.println("PASS: MANIAC 1.0.122 JAR patch assembled.");
        System.out.println("Safe ItemStack hover-name calls: " + hoverNameCalls);
        System.out.println("startRound reconciliation returns: " + roundReconcileCalls);
        System.out.println("Replaced classes: " + replacements.keySet());
    }

    private static void requirePatchClass(JarFile patchJar, String name,
                                          Map<String, byte[]> target) throws IOException {
        JarEntry entry = patchJar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Compiled patch is missing " + name);
        try (var in = patchJar.getInputStream(entry)) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length < 8 || bytes[0] != (byte) 0xCA || bytes[1] != (byte) 0xFE
                    || bytes[2] != (byte) 0xBA || bytes[3] != (byte) 0xBE) {
                throw new IllegalStateException("Invalid class file " + name);
            }
            target.put(name, bytes);
        }
    }

    private record TransformResult(byte[] bytes, int hoverNameCalls, int roundReconcileCalls) {
    }

    private static TransformResult transformMainClass(byte[] original) {
        ClassReader reader = new ClassReader(original);
        ClassNode node = new ClassNode(Opcodes.ASM9);
        reader.accept(node, ClassReader.EXPAND_FRAMES);

        int hoverNameCalls = 0;
        int roundReconcileCalls = 0;

        if (!node.name.equals("com/maniacgamemod/ManiacGameMod")) {
            throw new IllegalStateException("Unexpected class passed to main-class transformer: " + node.name);
        }

        for (MethodNode method : node.methods) {
            // Convert every direct ItemStack SRG setter call into a defensive
            // reflective helper. This includes both Yeti item names and any
            // other custom item names using the same potentially mismatched SRG.
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode call)) continue;
                if (call.getOpcode() == Opcodes.INVOKEVIRTUAL
                        && call.owner.equals(ITEM_STACK)
                        && call.name.equals("m_41714_")
                        && call.desc.equals(COMPONENT_DESC)) {
                    call.owner = "com/maniacgamemod/RoundIntegrityHooks";
                    call.name = "safeSetHoverName";
                    call.desc = "(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/network/chat/Component;)V";
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.itf = false;
                    hoverNameCalls++;
                }
            }

            // After the core startRound has assigned teams and spawn points,
            // reconcile every connected player before the method returns.
            if (method.name.equals("startRound")
                    && method.desc.equals(
                    "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;I)V")) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn.getOpcode() == Opcodes.RETURN) {
                        InsnList hook = new InsnList();
                        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
                        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                                "com/maniacgamemod/RoundIntegrityHooks",
                                "reconcileRoundParticipants",
                                "(Lnet/minecraft/server/MinecraftServer;)V",
                                false));
                        method.instructions.insertBefore(insn, hook);
                        roundReconcileCalls++;
                    }
                    insn = next;
                }
            }
        }

        if (hoverNameCalls == 0 && roundReconcileCalls == 0) {
            return new TransformResult(original, 0, 0);
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return new TransformResult(writer.toByteArray(), hoverNameCalls, roundReconcileCalls);
    }

    private static void verifyNoUnsafeHoverNameCalls(byte[] bytes) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && call.owner.equals(ITEM_STACK)
                        && call.name.equals("m_41714_")
                        && call.desc.equals(COMPONENT_DESC)) {
                    throw new IllegalStateException(
                            "Unsafe ItemStack.m_41714_(Component) call remains in " + method.name);
                }
            }
        }
    }
}
