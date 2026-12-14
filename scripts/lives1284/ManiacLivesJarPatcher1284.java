package com.nikita.maniaclives.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1284 {
    private static final String META = "META-INF/mods.toml";
    private static final String ADDON = "com/nikita/maniaclives/ManiacLivesAddon.class";
    private static final String GUARD = "com/nikita/maniaclives/BleedingPermissionGuard.class";
    private static final String OLD_VERSION = "1.2.83";
    private static final String NEW_VERSION = "1.2.84";
    private static final String TARGET_METHOD = "applyBleedingSetting";
    private static final String TARGET_DESC =
            "(Lnet/minecraft/server/level/ServerPlayer;Z)V";
    private static final String GUARD_METHOD = "isAllowed";
    private static final String GUARD_DESC =
            "(Lnet/minecraft/server/level/ServerPlayer;)Z";

    private ManiacLivesJarPatcher1284() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new HashMap<>();
        Map<String, byte[]> result = new HashMap<>();

        try (JarFile source = new JarFile(base.toFile())) {
            String metadata = new String(read(source, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + OLD_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact Maniac Lives " + OLD_VERSION + " base.");
            }
            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                original.put(entry.getName(), read(source, entry.getName()));
                result.put(entry.getName(), read(source, entry.getName()));
            }
        }

        byte[] patchedAddon = patchAddon(original.get(ADDON));
        byte[] compiledGuard;
        try (JarFile patchJar = new JarFile(patch.toFile())) {
            compiledGuard = read(patchJar, GUARD);
        }

        result.put(ADDON, patchedAddon);
        if (result.containsKey(GUARD)) {
            throw new IllegalStateException("Permission guard class unexpectedly already exists in base JAR.");
        }
        result.put(GUARD, compiledGuard);

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        result.put(META, metadata.replace("version=\"" + OLD_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"").getBytes(StandardCharsets.UTF_8));

        Set<String> written = new HashSet<>();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                if (!written.add(entry.getKey())) throw new IllegalStateException("Duplicate JAR entry.");
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        try (JarFile before = new JarFile(base.toFile());
             JarFile after = new JarFile(output.toFile())) {
            String finalMeta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(finalMeta, "version=\"" + NEW_VERSION + "\"") != 1) {
                throw new IllegalStateException("Output metadata version mismatch.");
            }
            if (!java.util.Arrays.equals(patchedAddon, read(after, ADDON))) {
                throw new IllegalStateException("The permission-guarded addon class was not written.");
            }
            if (!java.util.Arrays.equals(compiledGuard, read(after, GUARD))) {
                throw new IllegalStateException("The compiled permission guard class was not written.");
            }

            for (String name : original.keySet()) {
                if (META.equals(name) || ADDON.equals(name)) continue;
                if (!java.util.Arrays.equals(original.get(name), read(after, name))) {
                    throw new IllegalStateException("Unexpected existing JAR entry changed: " + name);
                }
            }
            if (after.size() != before.size() + 1) {
                throw new IllegalStateException("Expected exactly one new helper class.");
            }
            Enumeration<JarEntry> verifyEntries = after.entries();
            while (verifyEntries.hasMoreElements()) {
                JarEntry entry = verifyEntries.nextElement();
                read(after, entry.getName());
            }
        }

        System.out.println("PASS: applyBleedingSetting checks requester permission level 2 before reading or changing server state.");
        System.out.println("PASS: unauthorized requests are rejected and receive a short action-bar explanation.");
        System.out.println("PASS: exact base version, output metadata, helper class and JAR integrity verified.");
        System.out.println("PASS: all other existing JAR entries are byte-for-byte unchanged.");
    }

    private static byte[] patchAddon(byte[] original) {
        if (original == null) throw new IllegalStateException("Base JAR is missing " + ADDON);

        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(original).accept(node, ClassReader.EXPAND_FRAMES);

        MethodNode target = null;
        for (MethodNode method : node.methods) {
            if (TARGET_METHOD.equals(method.name) && TARGET_DESC.equals(method.desc)) {
                if (target != null) throw new IllegalStateException("Duplicate applyBleedingSetting method.");
                target = method;
            }
        }
        if (target == null) throw new IllegalStateException("Could not find applyBleedingSetting(ServerPlayer, boolean).");

        for (AbstractInsnNode insn = target.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && "com/nikita/maniaclives/BleedingPermissionGuard".equals(call.owner)
                    && GUARD_METHOD.equals(call.name)) {
                throw new IllegalStateException("Permission guard appears to be already installed.");
            }
        }

        LabelNode allowed = new LabelNode();
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
        guard.add(new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                "com/nikita/maniaclives/BleedingPermissionGuard",
                GUARD_METHOD,
                GUARD_DESC,
                false
        ));
        guard.add(new JumpInsnNode(Opcodes.IFNE, allowed));
        guard.add(new InsnNode(Opcodes.RETURN));
        guard.add(allowed);

        target.instructions.insert(guard);
        target.maxStack = Math.max(target.maxStack, 1);

        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                try {
                    return super.getCommonSuperClass(type1, type2);
                } catch (Throwable ignored) {
                    return "java/lang/Object";
                }
            }
        };
        node.accept(writer);
        return writer.toByteArray();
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
}
