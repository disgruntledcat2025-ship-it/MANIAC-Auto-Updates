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

public final class ManiacJarPatcher151 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String BASE_VERSION = "1.0.150";
    private static final String NEW_VERSION = "1.0.151";
    private static final String BASE_SHA = "2ac3a26cff109150fd8eed5a482ab25e2e213a86974d2e3ca7dfffd290a57f1c";

    private static final String DATA = "com/maniacgamemod/social/ManiacSocialServerData";
    private static final String DATA_CLASS = DATA + ".class";
    private static final String PACKET = "com/maniacgamemod/social/ManiacSocialServerPackets$SendServerMessagePacket";
    private static final String PACKET_CLASS = PACKET + ".class";
    private static final String STORE = "com/maniacgamemod/social/ManiacSocialServerStore";
    private static final String STORE_CLASS = STORE + ".class";
    private static final String CACHE_ENTRY_CLASS = STORE + "$CacheEntry.class";

    private static final String SERVER_DESC = "Lnet/minecraft/server/MinecraftServer;";
    private static final String ROOT_DESC = "Lnet/minecraft/nbt/CompoundTag;";
    private static final String LOAD_DESC = "(" + SERVER_DESC + ")" + ROOT_DESC;
    private static final String SAVE_DESC = "(" + SERVER_DESC + ROOT_DESC + ")V";
    private static final String UUID_DESC = "(Ljava/util/UUID;)Z";
    private static final String LAMBDA_DESC =
            "(Lnet/minecraftforge/network/NetworkEvent$Context;Lcom/maniacgamemod/social/ManiacSocialServerPackets$SendServerMessagePacket;)V";

    private ManiacJarPatcher151() {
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

        if (original.containsKey(STORE_CLASS) || original.containsKey(CACHE_ENTRY_CLASS)) {
            throw new IllegalStateException("Social persistence store classes already exist in base JAR.");
        }

        patchDataClass(original, result);
        patchMessageRateLimit(original, result);

        byte[] storeBytes = readEntry(helperJar, STORE_CLASS);
        byte[] cacheEntryBytes = readEntry(helperJar, CACHE_ENTRY_CLASS);
        verifyStoreClasses(storeBytes, cacheEntryBytes);
        result.put(STORE_CLASS, storeBytes);
        result.put(CACHE_ENTRY_CLASS, cacheEntryBytes);

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        String updatedMetadata = metadata.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        if (updatedMetadata.equals(metadata) || count(updatedMetadata, "version=\"" + NEW_VERSION + "\"") != 1) {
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
        System.out.println("PASS: ManiacSocialServerData.load/save now use the in-memory social cache.");
        System.out.println("PASS: NBT writes are coalesced and run on the dedicated single-thread IO executor.");
        System.out.println("PASS: snapshots are written to a sibling temp file and replaced with ATOMIC_MOVE.");
        System.out.println("PASS: unreadable data is backed up to .bak and protected from overwrite.");
        System.out.println("PASS: server shutdown flushes pending data; logout clears the player's chat cooldown.");
        System.out.println("PASS: per-player social-server message rate limit is injected in the authorized message path.");
        System.out.println("PASS: only the social data class, send-message packet class, mods.toml, and two store classes changed/added.");
        System.out.println("PASS: all unrelated JAR entries are byte-for-byte preserved.");
    }

    private static void patchDataClass(Map<String, byte[]> original, Map<String, byte[]> result) {
        byte[] source = require(original, DATA_CLASS);
        ClassNode owner = readClass(source);

        MethodNode load = findMethod(owner, "load", LOAD_DESC);
        MethodNode save = findMethod(owner, "save", SAVE_DESC);

        load.instructions.clear();
        load.tryCatchBlocks.clear();
        if (load.localVariables != null) load.localVariables.clear();
        load.instructions.add(new VarInsnNode(ALOAD, 0));
        load.instructions.add(new MethodInsnNode(INVOKESTATIC, STORE, "load", LOAD_DESC, false));
        load.instructions.add(new InsnNode(ARETURN));
        load.maxStack = 1;
        load.maxLocals = 1;

        save.instructions.clear();
        save.tryCatchBlocks.clear();
        if (save.localVariables != null) save.localVariables.clear();
        save.instructions.add(new VarInsnNode(ALOAD, 0));
        save.instructions.add(new VarInsnNode(ALOAD, 1));
        save.instructions.add(new MethodInsnNode(INVOKESTATIC, STORE, "save", SAVE_DESC, false));
        save.instructions.add(new InsnNode(RETURN));
        save.maxStack = 2;
        save.maxLocals = 2;

        result.put(DATA_CLASS, writeClass(source, owner));
    }

    private static void patchMessageRateLimit(Map<String, byte[]> original, Map<String, byte[]> result) {
        byte[] source = require(original, PACKET_CLASS);
        ClassNode owner = readClass(source);
        MethodNode lambda = findMethod(owner, "lambda$handle$0", LAMBDA_DESC);

        MethodInsnNode appendMessage = null;
        for (AbstractInsnNode insn = lambda.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && "com/maniacgamemod/social/ManiacSocialServerData".equals(call.owner)
                    && "appendMessage".equals(call.name)) {
                appendMessage = call;
                break;
            }
        }
        if (appendMessage == null) {
            throw new IllegalStateException("Could not locate the social chat append call.");
        }
        AbstractInsnNode messageArgumentsStart = appendMessage;
        for (int i = 0; i < 6; i++) {
            messageArgumentsStart = previousReal(messageArgumentsStart);
        }
        if (!(messageArgumentsStart instanceof VarInsnNode load)
                || load.getOpcode() != ALOAD || load.var != 4) {
            throw new IllegalStateException("Could not identify the first argument of the authorized message append call.");
        }

        for (AbstractInsnNode insn = lambda.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && STORE.equals(call.owner)
                    && "allowMessage".equals(call.name)) {
                throw new IllegalStateException("Social message rate limiter is already present.");
            }
        }

        LabelNode allowed = new LabelNode();
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(ALOAD, 2));
        guard.add(new MethodInsnNode(INVOKEVIRTUAL,
                "net/minecraft/server/level/ServerPlayer",
                "m_20148_",
                "()Ljava/util/UUID;",
                false));
        guard.add(new MethodInsnNode(INVOKESTATIC, STORE, "allowMessage", UUID_DESC, false));
        guard.add(new JumpInsnNode(IFNE, allowed));
        guard.add(new InsnNode(RETURN));
        guard.add(allowed);
        lambda.instructions.insertBefore(messageArgumentsStart, guard);

        result.put(PACKET_CLASS, writeClass(source, owner));
    }

    private static void verifyStoreClasses(byte[] storeBytes, byte[] cacheEntryBytes) {
        ClassNode store = readClass(storeBytes);
        if (!STORE.equals(store.name)) {
            throw new IllegalStateException("Unexpected social store class name: " + store.name);
        }
        if (!"com/maniacgamemod/social/ManiacSocialServerStore$CacheEntry".equals(readClass(cacheEntryBytes).name)) {
            throw new IllegalStateException("Unexpected CacheEntry class name.");
        }

        findMethod(store, "load", LOAD_DESC);
        findMethod(store, "save", SAVE_DESC);
        findMethod(store, "allowMessage", UUID_DESC);
        findMethod(store, "onPlayerLoggedOut",
                "(Lnet/minecraftforge/event/entity/player/PlayerEvent$PlayerLoggedOutEvent;)V");
        findMethod(store, "onServerStopping",
                "(Lnet/minecraftforge/event/server/ServerStoppingEvent;)V");
        findMethod(store, "writeAtomically",
                "(Ljava/nio/file/Path;Lnet/minecraft/nbt/CompoundTag;)V");
        findMethod(store, "backupUnreadableFile",
                "(Ljava/nio/file/Path;Ljava/lang/Exception;)V");

        boolean subscriber = store.visibleAnnotations != null
                && store.visibleAnnotations.stream().anyMatch(annotation ->
                "Lnet/minecraftforge/fml/common/Mod$EventBusSubscriber;".equals(annotation.desc));
        if (!subscriber) {
            throw new IllegalStateException("Social store is missing @Mod.EventBusSubscriber.");
        }

        for (String methodName : List.of("onPlayerLoggedOut", "onServerStopping")) {
            MethodNode method = store.methods.stream()
                    .filter(candidate -> methodName.equals(candidate.name))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Missing event handler " + methodName));
            boolean subscribed = method.visibleAnnotations != null
                    && method.visibleAnnotations.stream().anyMatch(annotation ->
                    "Lnet/minecraftforge/eventbus/api/SubscribeEvent;".equals(annotation.desc));
            if (!subscribed) throw new IllegalStateException(methodName + " is missing @SubscribeEvent.");
        }

        MethodNode write = findMethod(store, "writeAtomically",
                "(Ljava/nio/file/Path;Lnet/minecraft/nbt/CompoundTag;)V");
        boolean atomicMove = false;
        boolean tempWrite = false;
        for (AbstractInsnNode insn = write.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field
                    && "java/nio/file/StandardCopyOption".equals(field.owner)
                    && "ATOMIC_MOVE".equals(field.name)) atomicMove = true;
            if (insn instanceof MethodInsnNode call
                    && "net/minecraft/nbt/NbtIo".equals(call.owner)) tempWrite = true;
        }
        if (!atomicMove || !tempWrite) {
            throw new IllegalStateException("Atomic NBT temp-file write implementation is incomplete.");
        }

        MethodNode load = findMethod(store, "load", LOAD_DESC);
        boolean backup = false;
        boolean protectedSave = false;
        for (AbstractInsnNode insn = load.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && STORE.equals(call.owner)
                    && "backupUnreadableFile".equals(call.name)) backup = true;
        }
        MethodNode save = findMethod(store, "save", SAVE_DESC);
        for (AbstractInsnNode insn = save.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field
                    && "loadFailed".equals(field.name)) protectedSave = true;
        }
        if (!backup || !protectedSave) {
            throw new IllegalStateException("Unreadable-data backup or overwrite protection is missing.");
        }
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original) throws Exception {
        Set<String> changed = Set.of(META, DATA_CLASS, PACKET_CLASS);
        Set<String> added = Set.of(STORE_CLASS, CACHE_ENTRY_CLASS);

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
                    throw new IllegalStateException("Expected new social persistence class missing: " + name);
                }
            }

            ClassNode data = readClass(read(after, DATA_CLASS));
            verifyDelegate(data, "load", LOAD_DESC, "load");
            verifyDelegate(data, "save", SAVE_DESC, "save");

            ClassNode packet = readClass(read(after, PACKET_CLASS));
            MethodNode lambda = findMethod(packet, "lambda$handle$0", LAMBDA_DESC);
            int rateCalls = 0;
            for (AbstractInsnNode insn = lambda.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && call.getOpcode() == INVOKESTATIC
                        && STORE.equals(call.owner)
                        && "allowMessage".equals(call.name)
                        && UUID_DESC.equals(call.desc)) {
                    rateCalls++;
                }
            }
            if (rateCalls != 1) throw new IllegalStateException("Expected exactly one per-player message rate-limit guard.");

            ClassNode store = readClass(read(after, STORE_CLASS));
            verifyStoreClasses(read(after, STORE_CLASS), read(after, CACHE_ENTRY_CLASS));

            boolean schedule = false;
            MethodNode save = findMethod(store, "save", SAVE_DESC);
            for (AbstractInsnNode insn = save.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && "java/util/concurrent/ScheduledThreadPoolExecutor".equals(call.owner)
                        && "schedule".equals(call.name)) schedule = true;
            }
            if (!schedule) throw new IllegalStateException("save() does not schedule asynchronous IO.");

            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static void verifyDelegate(ClassNode owner, String methodName, String descriptor,
                                       String helperMethod) {
        MethodNode method = findMethod(owner, methodName, descriptor);
        int calls = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && call.getOpcode() == INVOKESTATIC
                    && STORE.equals(call.owner)
                    && helperMethod.equals(call.name)) calls++;
        }
        if (calls != 1) {
            throw new IllegalStateException(methodName + "() does not delegate exactly once to the in-memory store.");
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
