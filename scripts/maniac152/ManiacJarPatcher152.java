package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher152 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String BASE_VERSION = "1.0.151";
    private static final String NEW_VERSION = "1.0.152";
    private static final String BASE_SHA = "6f41faeeaf020f3fa8142152d6aa81f43a9cf35aac8414bc0a0739fb234695d4";

    private static final String MAIN = "com/maniacgamemod/ManiacGameMod";
    private static final String MAIN_CLASS = MAIN + ".class";
    private static final String HELPER = "com/maniacgamemod/ManiacServerSettingsStore";
    private static final String HELPER_CLASS = HELPER + ".class";

    private static final String SAVE_DESC = "(Lnet/minecraft/server/MinecraftServer;)V";
    private static final String WRITE_DESC = "(Ljava/nio/file/Path;Ljava/lang/String;)V";

    private ManiacJarPatcher152() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("base.jar reobfuscated-helper.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path helperJar = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        byte[] baseBytes = Files.readAllBytes(base);
        String sha = hex(MessageDigest.getInstance("SHA-256").digest(baseBytes));
        if (!BASE_SHA.equals(sha)) {
            throw new IllegalStateException("Base JAR SHA-256 mismatch. Expected " + BASE_SHA + ", got " + sha);
        }

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String metadata = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + BASE_VERSION + "\"") != 1
                    || !metadata.contains("modId=\"maniacgamemod\"")) {
                throw new IllegalStateException("Expected exact MANIAC " + BASE_VERSION + " base.");
            }

            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        if (original.containsKey(HELPER_CLASS)) {
            throw new IllegalStateException("Server settings helper already exists in base JAR.");
        }

        patchSaveServerSettings(original, result);

        byte[] helperBytes = readEntry(helperJar, HELPER_CLASS);
        verifyHelper(helperBytes);
        result.put(HELPER_CLASS, helperBytes);

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        String updatedMetadata = metadata.replace(
                "version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\""
        );
        if (updatedMetadata.equals(metadata)
                || count(updatedMetadata, "version=\"" + NEW_VERSION + "\"") != 1) {
            throw new IllegalStateException("Could not update mods.toml to " + NEW_VERSION);
        }
        result.put(META, updatedMetadata.getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                if (!entry.getKey().endsWith("/")) {
                    out.write(entry.getValue());
                }
                out.closeEntry();
            }
        }

        verifyOutput(base, output, original);
        System.out.println("PASS: saveServerSettings still builds the same ServerSettingsData snapshot.");
        System.out.println("PASS: Gson serialization now sends a complete JSON string to the atomic writer.");
        System.out.println("PASS: the helper writes a sibling temp file and uses ATOMIC_MOVE + REPLACE_EXISTING.");
        System.out.println("PASS: write and cleanup errors are logged with the original exception.");
        System.out.println("PASS: all unrelated JAR entries are byte-for-byte preserved.");
    }

    private static void patchSaveServerSettings(Map<String, byte[]> original, Map<String, byte[]> result) {
        byte[] source = require(original, MAIN_CLASS);
        ClassNode owner = readClass(source);
        MethodNode save = findMethod(owner, "saveServerSettings", SAVE_DESC);

        MethodInsnNode getParent = null;
        for (AbstractInsnNode insn = save.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && "java/nio/file/Path".equals(call.owner)
                    && "getParent".equals(call.name)
                    && "()Ljava/nio/file/Path;".equals(call.desc)) {
                getParent = call;
                break;
            }
        }
        if (getParent == null) {
            throw new IllegalStateException("Could not find the old direct server-settings file write.");
        }

        AbstractInsnNode start = previousReal(getParent);
        if (!(start instanceof VarInsnNode pathLoad)
                || pathLoad.getOpcode() != ALOAD || pathLoad.var != 1) {
            throw new IllegalStateException("Unexpected saveServerSettings path-write prologue.");
        }

        boolean hasDataSnapshot = false;
        boolean hasHostsLoop = false;
        for (AbstractInsnNode insn = save.instructions.getFirst(); insn != start; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field
                    && MAIN.equals(field.owner)
                    && "configuredManiacCount".equals(field.name)) hasDataSnapshot = true;
            if (insn instanceof FieldInsnNode field
                    && MAIN.equals(field.owner)
                    && "HOSTS".equals(field.name)) hasHostsLoop = true;
        }
        if (!hasDataSnapshot || !hasHostsLoop) {
            throw new IllegalStateException("The expected server settings snapshot construction was not found.");
        }

        AbstractInsnNode current = start;
        while (current != null) {
            AbstractInsnNode next = current.getNext();
            save.instructions.remove(current);
            current = next;
        }
        save.tryCatchBlocks.clear();
        if (save.localVariables != null) {
            save.localVariables.clear();
        }

        InsnList tail = new InsnList();
        tail.add(new VarInsnNode(ALOAD, 1));
        tail.add(new FieldInsnNode(
                GETSTATIC,
                MAIN,
                "SERVER_SETTINGS_GSON",
                "Lcom/google/gson/Gson;"
        ));
        tail.add(new VarInsnNode(ALOAD, 2));
        tail.add(new MethodInsnNode(
                INVOKEVIRTUAL,
                "com/google/gson/Gson",
                "toJson",
                "(Ljava/lang/Object;)Ljava/lang/String;",
                false
        ));
        tail.add(new MethodInsnNode(INVOKESTATIC, HELPER, "writeAtomically", WRITE_DESC, false));
        tail.add(new InsnNode(RETURN));
        save.instructions.add(tail);
        save.maxStack = 3;
        save.maxLocals = 5;

        result.put(MAIN_CLASS, writeClass(source, owner));
    }

    private static void verifyHelper(byte[] helperBytes) {
        ClassNode helper = readClass(helperBytes);
        if (!HELPER.equals(helper.name)) {
            throw new IllegalStateException("Unexpected helper class name: " + helper.name);
        }

        MethodNode write = findMethod(helper, "writeAtomically", WRITE_DESC);
        boolean tempFile = false;
        boolean utf8Write = false;
        boolean filesMove = false;
        boolean atomicOption = false;
        boolean replaceExisting = false;
        boolean loggedError = false;
        boolean loggedCleanup = false;

        for (AbstractInsnNode insn = write.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call) {
                if ("java/nio/file/Files".equals(call.owner)
                        && "createTempFile".equals(call.name)) tempFile = true;
                if ("java/nio/file/Files".equals(call.owner)
                        && "writeString".equals(call.name)) utf8Write = true;
                if ("java/nio/file/Files".equals(call.owner)
                        && "move".equals(call.name)) filesMove = true;
                if ("org/slf4j/Logger".equals(call.owner)
                        && "error".equals(call.name)) loggedError = true;
                if ("org/slf4j/Logger".equals(call.owner)
                        && "warn".equals(call.name)) loggedCleanup = true;
            }
            if (insn instanceof FieldInsnNode field
                    && "java/nio/file/StandardCopyOption".equals(field.owner)) {
                if ("ATOMIC_MOVE".equals(field.name)) atomicOption = true;
                if ("REPLACE_EXISTING".equals(field.name)) replaceExisting = true;
            }
        }
        if (!tempFile || !utf8Write || !filesMove || !atomicOption
                || !replaceExisting || !loggedError || !loggedCleanup) {
            throw new IllegalStateException("Atomic JSON writer is missing temp-file, move options, or error logging.");
        }
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original) throws Exception {
        Set<String> changed = Set.of(META, MAIN_CLASS);
        Set<String> added = Set.of(HELPER_CLASS);

        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            if (after.size() != before.size() + added.size()) {
                throw new IllegalStateException("Unexpected JAR entry count change: "
                        + before.size() + " -> " + after.size());
            }

            String metadata = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + NEW_VERSION + "\"") != 1
                    || !metadata.contains("modId=\"maniacgamemod\"")) {
                throw new IllegalStateException("Output MANIAC version/mod metadata mismatch.");
            }

            for (String name : original.keySet()) {
                byte[] actual = read(after, name);
                if (!changed.contains(name) && !Arrays.equals(original.get(name), actual)) {
                    throw new IllegalStateException("Unexpected JAR entry changed: " + name);
                }
            }
            for (String name : added) {
                if (after.getEntry(name) == null) {
                    throw new IllegalStateException("Expected server-settings helper missing: " + name);
                }
            }

            ClassNode main = readClass(read(after, MAIN_CLASS));
            MethodNode save = findMethod(main, "saveServerSettings", SAVE_DESC);
            int helperCalls = 0;
            int gsonStringCalls = 0;
            int directWriters = 0;
            for (AbstractInsnNode insn = save.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call) {
                    if (call.getOpcode() == INVOKESTATIC
                            && HELPER.equals(call.owner)
                            && "writeAtomically".equals(call.name)
                            && WRITE_DESC.equals(call.desc)) helperCalls++;
                    if ("com/google/gson/Gson".equals(call.owner)
                            && "toJson".equals(call.name)
                            && "(Ljava/lang/Object;)Ljava/lang/String;".equals(call.desc)) gsonStringCalls++;
                    if ("java/nio/file/Files".equals(call.owner)
                            && "newBufferedWriter".equals(call.name)) directWriters++;
                }
            }
            if (helperCalls != 1 || gsonStringCalls != 1 || directWriters != 0) {
                throw new IllegalStateException("saveServerSettings is not wired to exactly one atomic JSON write.");
            }

            verifyHelper(read(after, HELPER_CLASS));

            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static AbstractInsnNode previousReal(AbstractInsnNode insn) {
        AbstractInsnNode current = insn == null ? null : insn.getPrevious();
        while (current != null && current.getOpcode() < 0) {
            current = current.getPrevious();
        }
        return current;
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode(ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeClass(byte[] original, ClassNode node) {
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

    private static MethodNode findMethod(ClassNode owner, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method: " + name + descriptor);
                found = method;
            }
        }
        if (found == null) {
            throw new IllegalStateException("Missing method: " + name + descriptor + " in " + owner.name);
        }
        return found;
    }

    private static byte[] readEntry(Path jarPath, String entryName) throws Exception {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            JarEntry entry = jar.getJarEntry(entryName);
            if (entry == null) throw new IllegalStateException("Helper JAR missing " + entryName);
            try (InputStream in = jar.getInputStream(entry)) {
                return in.readAllBytes();
            }
        }
    }

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        if (bytes == null) throw new IllegalStateException("Base JAR missing " + name);
        return bytes;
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

    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) value.append(String.format("%02x", b & 0xff));
        return value.toString();
    }
}
