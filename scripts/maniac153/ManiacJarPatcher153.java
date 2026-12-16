package com.maniacgamemod.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.AbstractInsnNode;

/**
 * Builds MANIAC 1.0.153 from the exact 1.0.152 binary while making the internal
 * core API package-private and replacing the four reflective hook classes.
 */
public final class ManiacJarPatcher153 {
    private static final String CORE = "com/maniacgamemod/ManiacGameMod";
    private static final String CORE_CLASS = CORE + ".class";
    private static final String MODS_TOML = "META-INF/mods.toml";

    private static final Map<String, String> FIELDS = Map.ofEntries(
        Map.entry("gameActive", "Z"),
        Map.entry("hostUuid", "Ljava/util/UUID;"),
        Map.entry("preRoundTicks", "I"),
        Map.entry("PRE_ROUND_LOCK_POS", "Ljava/util/Map;"),
        Map.entry("manualMode", "Z"),
        Map.entry("rouletteActive", "Z"),
        Map.entry("rouletteTicksLeft", "I"),
        Map.entry("rouletteHostUuid", "Ljava/util/UUID;"),
        Map.entry("rouletteWinnerUuid", "Ljava/util/UUID;"),
        Map.entry("configuredManiacCount", "I"),
        Map.entry("maniacAbilityMode", "I"),
        Map.entry("MANIAC_ABILITY_COOLDOWN", "Ljava/util/Map;"),
        Map.entry("MANIAC_ABILITY_USES", "Ljava/util/Map;"),
        Map.entry("ROUND_MANIAC_TYPES", "Ljava/util/Map;"),
        Map.entry("MANUAL_MANIACS", "Ljava/util/Set;"),
        Map.entry("MANUAL_SURVIVORS", "Ljava/util/Set;"),
        Map.entry("selectedManiacType", "I"),
        Map.entry("ROUND_SPAWN_ASSIGNMENTS", "Ljava/util/Map;"),
        Map.entry("ROUND_MANIAC_SPAWN_ASSIGNMENTS", "Ljava/util/Map;")
    );

    private static final Map<String, String> METHODS = Map.ofEntries(
        Map.entry("getAbilityCooldownForTrapCount", "(Lnet/minecraft/server/level/ServerPlayer;)I"),
        Map.entry("getAbilityUsesForTrapCount", "(Lnet/minecraft/server/level/ServerPlayer;)I"),
        Map.entry("setLivesRouletteGuard", "(Lnet/minecraft/server/MinecraftServer;Z)V"),
        Map.entry("isHost", "(Lnet/minecraft/server/level/ServerPlayer;)Z"),
        Map.entry("spawnManiacPlayer", "(Lnet/minecraft/server/level/ServerPlayer;)V"),
        Map.entry("spawnPlayer", "(Lnet/minecraft/server/level/ServerPlayer;)V"),
        Map.entry("forceSurvivalMode", "(Lnet/minecraft/server/level/ServerPlayer;)V"),
        Map.entry("scoreboardHasManiac", "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;)Z"),
        Map.entry("endRound", "(Lnet/minecraft/server/MinecraftServer;)V"),
        Map.entry("beginRoleRoulette", "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;I)V"),
        Map.entry("tickRoleRoulette", "(Lnet/minecraft/server/MinecraftServer;)V")
    );

    private static final String[] REPLACED_CLASSES = {
        "com/maniacgamemod/RoundIntegrityHooks.class",
        "com/maniacgamemod/RoundIntegrityHooksExtra.class",
        "com/maniacgamemod/ManiacAbilityRecoveryHooks.class",
        "com/maniacgamemod/IcicleChargeHooks.class",
        "com/maniacgamemod/YetiTrapTestCommand.class"
    };

    private ManiacJarPatcher153() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                "Usage: ManiacJarPatcher153 base-1.0.152.jar compiled-hooks.jar output-1.0.153.jar");
        }
        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);

        Map<String, byte[]> replacements = readReplacementClasses(patch);
        byte[] patchedCore = null;
        int changedMetadata = 0;
        output.toAbsolutePath().getParent().toFile().mkdirs();

        try (JarFile baseJar = new JarFile(base.toFile());
             JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metadataEntry = baseJar.getJarEntry(MODS_TOML);
            if (metadataEntry == null) throw new IllegalStateException("Base JAR has no META-INF/mods.toml");
            String metadata;
            try (var in = baseJar.getInputStream(metadataEntry)) {
                metadata = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!metadata.contains("modId=\"maniacgamemod\"")
                    || !metadata.contains("version=\"1.0.152\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.152 base JAR.");
            }

            var entries = baseJar.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                if (replacements.containsKey(name)) continue;
                if (isSignatureFile(name)) continue;

                byte[] data;
                try (var in = baseJar.getInputStream(old)) {
                    data = in.readAllBytes();
                }

                if (CORE_CLASS.equals(name)) {
                    data = makeCoreApiPackagePrivate(data);
                    patchedCore = data;
                } else if (MODS_TOML.equals(name)) {
                    String next = metadata.replace("version=\"1.0.152\"", "version=\"1.0.153\"");
                    if (next.equals(metadata)) {
                        throw new IllegalStateException("Could not update MANIAC Forge version to 1.0.153.");
                    }
                    metadata = next;
                    data = metadata.getBytes(StandardCharsets.UTF_8);
                    changedMetadata++;
                }

                JarEntry entry = new JarEntry(name);
                entry.setTime(old.getTime());
                out.putNextEntry(entry);
                out.write(data);
                out.closeEntry();
            }

            if (patchedCore == null) throw new IllegalStateException("ManiacGameMod.class was not found.");
            for (Map.Entry<String, byte[]> replacement : replacements.entrySet()) {
                JarEntry entry = new JarEntry(replacement.getKey());
                out.putNextEntry(entry);
                out.write(replacement.getValue());
                out.closeEntry();
            }
        }

        if (changedMetadata != 1) {
            throw new IllegalStateException("Expected exactly one mods.toml version update, found " + changedMetadata);
        }

        verifyCoreApi(patchedCore);
        verifyOutput(output);
        System.out.println("PASS: MANIAC 1.0.152 core API members changed from private to package-private.");
        System.out.println("PASS: all five hook source classes were compiled and replaced.");
        System.out.println("PASS: hook bytecode has direct ManiacGameMod calls and no own-class reflection string.");
        System.out.println("PASS: metadata updated to MANIAC 1.0.153; JAR integrity verified.");
    }

    private static Map<String, byte[]> readReplacementClasses(Path patch) throws IOException {
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(patch.toFile())) {
            for (String name : REPLACED_CLASSES) {
                JarEntry entry = jar.getJarEntry(name);
                if (entry == null) throw new IllegalStateException("Compiled helper JAR is missing " + name);
                try (var in = jar.getInputStream(entry)) {
                    byte[] data = in.readAllBytes();
                    if (data.length < 8 || data[0] != (byte)0xCA || data[1] != (byte)0xFE
                            || data[2] != (byte)0xBA || data[3] != (byte)0xBE) {
                        throw new IllegalStateException("Invalid compiled class: " + name);
                    }
                    result.put(name, data);
                }
            }
            if (jar.getJarEntry(CORE_CLASS) != null) {
                throw new IllegalStateException("Compile-time ManiacGameMod stub must not be packaged.");
            }
        }
        return result;
    }

    private static byte[] makeCoreApiPackagePrivate(byte[] original) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(original).accept(node, 0);
        if (!CORE.equals(node.name)) throw new IllegalStateException("Unexpected core class " + node.name);

        Set<String> foundFields = new LinkedHashSet<>();
        for (FieldNode field : node.fields) {
            String expectedDesc = FIELDS.get(field.name);
            if (expectedDesc == null) continue;
            if (!expectedDesc.equals(field.desc)) continue;
            ensurePrivate(field.access, "field " + field.name);
            field.access &= ~Opcodes.ACC_PRIVATE;
            foundFields.add(field.name);
        }

        Set<String> foundMethods = new LinkedHashSet<>();
        for (MethodNode method : node.methods) {
            String expectedDesc = METHODS.get(method.name);
            if (expectedDesc == null || !expectedDesc.equals(method.desc)) continue;
            ensurePrivate(method.access, "method " + method.name + method.desc);
            method.access &= ~Opcodes.ACC_PRIVATE;
            foundMethods.add(method.name);
        }

        if (!foundFields.equals(FIELDS.keySet())) {
            Set<String> missing = new LinkedHashSet<>(FIELDS.keySet());
            missing.removeAll(foundFields);
            throw new IllegalStateException("Core fields did not match MANIAC 1.0.152: " + missing);
        }
        if (!foundMethods.equals(METHODS.keySet())) {
            Set<String> missing = new LinkedHashSet<>(METHODS.keySet());
            missing.removeAll(foundMethods);
            throw new IllegalStateException("Core methods did not match MANIAC 1.0.152: " + missing);
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static void ensurePrivate(int access, String member) {
        int visibility = access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED);
        if (visibility != Opcodes.ACC_PRIVATE) {
            throw new IllegalStateException("Expected " + member + " to be private in MANIAC 1.0.152; flags=" + access);
        }
    }

    private static void verifyCoreApi(byte[] bytes) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, 0);
        for (FieldNode field : node.fields) {
            if (!FIELDS.containsKey(field.name)) continue;
            int vis = field.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED);
            if (vis != 0) throw new IllegalStateException("Core field is not package-private: " + field.name);
        }
        for (MethodNode method : node.methods) {
            String expectedDesc = METHODS.get(method.name);
            if (expectedDesc == null || !expectedDesc.equals(method.desc)) continue;
            int vis = method.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED);
            if (vis != 0) throw new IllegalStateException("Core method is not package-private: " + method.name + method.desc);
        }
    }

    private static void verifyOutput(Path output) throws Exception {
        try (JarFile jar = new JarFile(output.toFile())) {
            if (jar.getJarEntry(CORE_CLASS) == null) throw new IllegalStateException("Core class missing from output.");
            for (String name : REPLACED_CLASSES) {
                JarEntry entry = jar.getJarEntry(name);
                if (entry == null) throw new IllegalStateException("Output missing " + name);
                try (var in = jar.getInputStream(entry)) {
                    verifyNoOwnClassReflection(in.readAllBytes(), name);
                }
            }
            String meta;
            try (var in = jar.getInputStream(jar.getJarEntry(MODS_TOML))) {
                meta = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!meta.contains("version=\"1.0.153\"")) {
                throw new IllegalStateException("Output metadata version is not 1.0.153.");
            }
            if (jar.getEntry("com/maniacgamemod/ManiacGameMod.class") == null) {
                throw new IllegalStateException("Main mod class was not retained.");
            }
        }
        try (JarFile jar = new JarFile(output.toFile())) {
            if (jar.getEntry("com/maniacgamemod/ManiacGameMod.class") == null) {
                throw new IllegalStateException("Invalid final JAR.");
            }
        }
    }

    private static void verifyNoOwnClassReflection(byte[] bytes, String className) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, 0);
        boolean hasCoreCall = false;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode ldc
                        && "com.maniacgamemod.ManiacGameMod".equals(ldc.cst)) {
                    throw new IllegalStateException(className + " still contains the ManiacGameMod reflection class string.");
                }
                if (insn instanceof MethodInsnNode call && CORE.equals(call.owner)) {
                    hasCoreCall = true;
                }
            }
        }
        if (!hasCoreCall) {
            throw new IllegalStateException(className + " does not call the core class through typed bytecode.");
        }
    }

    private static boolean isSignatureFile(String name) {
        String upper = name.toUpperCase(java.util.Locale.ROOT);
        return upper.startsWith("META-INF/")
                && (upper.endsWith(".SF") || upper.endsWith(".RSA")
                    || upper.endsWith(".DSA") || upper.endsWith(".EC"));
    }
}
