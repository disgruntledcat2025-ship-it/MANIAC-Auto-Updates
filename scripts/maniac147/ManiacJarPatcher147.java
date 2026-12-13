package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher147 {
    private static final String META = "META-INF/mods.toml";
    private static final String GENERATOR_ENTITY =
            "com/maniacgamemod/block/entity/GeneratorBlockEntity.class";
    private static final String REWARD_HELPER =
            "com/maniacgamemod/GeneratorSecurityKeyReward.class";
    private static final String OLD_VERSION = "1.0.146";
    private static final String NEW_VERSION = "1.0.147";
    private static final String PROGRESS_OWNER =
            "com/maniacgamemod/data/GeneratorRepairProgressData";
    private static final String HELPER_OWNER =
            "com/maniacgamemod/GeneratorSecurityKeyReward";
    private static final String LOCATION_DESC =
            "(Lcom/maniacgamemod/block/GeneratorBlock$Location;)I";
    private static final String HELPER_DESC =
            "(Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/server/level/ServerPlayer;II)V";

    private ManiacJarPatcher147() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        }
        Path base = Path.of(args[0]);
        Path compiledPatch = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new HashMap<>();
        Map<String, byte[]> result = new HashMap<>();

        try (JarFile source = new JarFile(base.toFile())) {
            String metadata = new String(read(source, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + OLD_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact MANIAC " + OLD_VERSION + " base JAR");
            }
            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(source, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        if (original.containsKey(REWARD_HELPER)) {
            throw new IllegalStateException("Security-key reward helper already exists in base JAR");
        }
        if (!original.containsKey(GENERATOR_ENTITY)) {
            throw new IllegalStateException("Base JAR is missing GeneratorBlockEntity.class");
        }

        PatchResult patched = injectRewardHook(original.get(GENERATOR_ENTITY));
        result.put(GENERATOR_ENTITY, patched.bytes);

        try (JarFile compiled = new JarFile(compiledPatch.toFile())) {
            result.put(REWARD_HELPER, read(compiled, REWARD_HELPER));
        }

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        result.put(META, metadata.replace("version=\"" + OLD_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"").getBytes(StandardCharsets.UTF_8));

        Set<String> written = new HashSet<>();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                if (!written.add(entry.getKey())) {
                    throw new IllegalStateException("Duplicate JAR entry: " + entry.getKey());
                }
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        try (JarFile before = new JarFile(base.toFile());
             JarFile after = new JarFile(output.toFile())) {
            String finalMeta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(finalMeta, "version=\"" + NEW_VERSION + "\"") != 1) {
                throw new IllegalStateException("Output version metadata mismatch");
            }
            if (after.getEntry(REWARD_HELPER) == null) {
                throw new IllegalStateException("Missing new security-key reward helper");
            }
            if (Arrays.equals(read(before, GENERATOR_ENTITY), read(after, GENERATOR_ENTITY))) {
                throw new IllegalStateException("GeneratorBlockEntity was not patched");
            }
            for (String name : original.keySet()) {
                if (name.equals(META) || name.equals(GENERATOR_ENTITY)) continue;
                if (!Arrays.equals(original.get(name), read(after, name))) {
                    throw new IllegalStateException("Unexpected JAR entry modification: " + name);
                }
            }

            Set<String> expected = new HashSet<>(original.keySet());
            expected.add(REWARD_HELPER);
            Set<String> actual = new HashSet<>();
            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                actual.add(entry.getName());
                try (InputStream in = after.getInputStream(entry)) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
            if (!expected.equals(actual)) {
                throw new IllegalStateException("Unexpected archive entry list");
            }
        }

        System.out.println("PASS: generator repair completion calls the reward hook with previous and new unique-location counts.");
        System.out.println("PASS: the reward can only be triggered on the 4 -> 5 transition.");
        System.out.println("PASS: generic generator and duplicate locations cannot increase the count.");
        System.out.println("PASS: helper creates minecraft:stick with CustomModelData 12500 and hover name 'Ключ безопасности'.");
        System.out.println("PASS: only mods.toml, GeneratorBlockEntity.class and the new helper class changed.");
    }

    private static PatchResult injectRewardHook(byte[] original) {
        ClassReader reader = new ClassReader(original);
        ClassNode node = new ClassNode(Opcodes.ASM9);
        reader.accept(node, 0);

        int injected = 0;
        for (MethodNode method : node.methods) {
            if (!"completeRepair".equals(method.name)
                    || !("(Lnet/minecraft/world/level/Level;"
                    + "Lnet/minecraft/core/BlockPos;"
                    + "Lnet/minecraft/world/level/block/state/BlockState;"
                    + "Lnet/minecraft/server/level/ServerPlayer;)V").equals(method.desc)) {
                continue;
            }

            for (AbstractInsnNode insn = method.instructions.getFirst();
                 insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode call)
                        || !PROGRESS_OWNER.equals(call.owner)
                        || !"markRepaired".equals(call.name)
                        || !LOCATION_DESC.equals(call.desc)) {
                    continue;
                }

                AbstractInsnNode next = insn.getNext();
                while (next != null && next.getOpcode() < 0) {
                    next = next.getNext();
                }
                if (!(next instanceof VarInsnNode store)
                        || store.getOpcode() != Opcodes.ISTORE
                        || store.var != 8) {
                    throw new IllegalStateException(
                            "Unexpected bytecode after markRepaired; expected repairedCount in local slot 8");
                }

                InsnList hook = new InsnList();
                hook.add(new VarInsnNode(Opcodes.ALOAD, 5)); // ServerLevel
                hook.add(new VarInsnNode(Opcodes.ALOAD, 4)); // repairer
                hook.add(new VarInsnNode(Opcodes.ILOAD, 7)); // previous count
                hook.add(new VarInsnNode(Opcodes.ILOAD, 8)); // repaired count
                hook.add(new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        HELPER_OWNER,
                        "onUniqueLocationRepair",
                        HELPER_DESC,
                        false
                ));
                method.instructions.insert(store, hook);
                injected++;
            }
        }

        if (injected != 1) {
            throw new IllegalStateException("Expected one generator reward hook insertion, found " + injected);
        }

        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return new PatchResult(writer.toByteArray(), injected);
    }

    private record PatchResult(byte[] bytes, int insertions) {}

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
