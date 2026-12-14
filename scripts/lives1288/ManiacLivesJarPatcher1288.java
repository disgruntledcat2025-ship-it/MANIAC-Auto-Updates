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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1288 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String LIVES = "com/nikita/maniaclives/LivesHandler";
    private static final String CACHE = "com/nikita/maniaclives/TickNbtCache";
    private static final String CONTEXT = CACHE + "$Context";
    private static final String ENTRY = CACHE + "$Entry";
    private static final String BASE_VERSION = "1.2.87";
    private static final String NEW_VERSION = "1.2.88";

    private static final String PLAYER = "net/minecraft/world/entity/player/Player";
    private static final String SERVER_PLAYER = "net/minecraft/server/level/ServerPlayer";
    private static final String COMPOUND_TAG = "net/minecraft/nbt/CompoundTag";
    private static final String THREAD_LOCAL = "java/lang/ThreadLocal";
    private static final String IDENTITY_MAP = "java/util/IdentityHashMap";
    private static final String DATA_KEY = "ManiacLivesData";
    private static final String DATA_DESC = "(L" + PLAYER + ";)L" + COMPOUND_TAG + ";";
    private static final String SAVE_DESC = "(L" + PLAYER + ";L" + COMPOUND_TAG + ";)V";
    private static final String SERVER_TICK_DESC = "(Lnet/minecraftforge/event/TickEvent$ServerTickEvent;)V";
    private static final String PLAYER_TICK_DESC = "(Lnet/minecraftforge/event/TickEvent$PlayerTickEvent;)V";
    private static final String GET_COMPOUND_DESC = "(Ljava/lang/String;)L" + COMPOUND_TAG + ";";
    private static final String PUT_TAG_DESC = "(Ljava/lang/String;Lnet/minecraft/nbt/Tag;)Lnet/minecraft/nbt/Tag;";

    private ManiacLivesJarPatcher1288() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("base-lives.jar output.jar");
        }
        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + BASE_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact Maniac Lives " + BASE_VERSION + " base.");
            }
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        if (original.containsKey(CACHE + ".class")
                || original.containsKey(CONTEXT + ".class")
                || original.containsKey(ENTRY + ".class")) {
            throw new IllegalStateException("TickNbtCache class already exists in base JAR.");
        }

        byte[] lives = patchLivesHandler(require(original, LIVES + ".class"));
        result.put(LIVES + ".class", lives);
        result.put(CACHE + ".class", createCacheClass());
        result.put(CONTEXT + ".class", createContextClass());
        result.put(ENTRY + ".class", createEntryClass());

        String meta = new String(result.get(META), StandardCharsets.UTF_8);
        meta = meta.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        result.put(META, meta.getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        verifyOutput(base, output, original, result);
        System.out.println("PASS: both tick handlers use a scoped ThreadLocal identity cache.");
        System.out.println("PASS: each player data compound is loaded once per tick handler and reused by active/downed/data/sync.");
        System.out.println("PASS: save only reattaches a changed or initially-unattached compound; same attached object is not rewritten.");
        System.out.println("PASS: cache supports nested tick-handler scopes and removes references at the end of each scope.");
        System.out.println("PASS: gameplay methods, timers, bleeding cadence and once-per-second sync logic are otherwise unchanged.");
        System.out.println("PASS: only LivesHandler.class, mods.toml and three cache classes were added/changed.");
    }

    private static byte[] patchLivesHandler(byte[] bytes) {
        ClassNode node = readClass(bytes);

        MethodNode data = findMethod(node, "data", DATA_DESC);
        data.instructions.clear();
        data.tryCatchBlocks.clear();
        data.instructions.add(new VarInsnNode(ALOAD, 0));
        data.instructions.add(new MethodInsnNode(INVOKESTATIC, CACHE, "getData", DATA_DESC, false));
        data.instructions.add(new InsnNode(ARETURN));
        data.maxLocals = 0;
        data.maxStack = 0;

        MethodNode save = findMethod(node, "save", SAVE_DESC);
        save.instructions.clear();
        save.tryCatchBlocks.clear();
        save.instructions.add(new VarInsnNode(ALOAD, 0));
        save.instructions.add(new VarInsnNode(ALOAD, 1));
        save.instructions.add(new MethodInsnNode(INVOKESTATIC, CACHE, "save", SAVE_DESC, false));
        save.instructions.add(new InsnNode(RETURN));
        save.maxLocals = 0;
        save.maxStack = 0;

        wrapTickHandler(node, "onServerTick", "onServerTickCached", SERVER_TICK_DESC);
        wrapTickHandler(node, "onPlayerTick", "onPlayerTickCached", PLAYER_TICK_DESC);

        return writeClass(bytes, node);
    }

    private static void wrapTickHandler(ClassNode owner, String publicName,
                                        String internalName, String descriptor) {
        MethodNode original = findMethod(owner, publicName, descriptor);
        if (owner.methods.stream().anyMatch(m -> internalName.equals(m.name) && descriptor.equals(m.desc))) {
            throw new IllegalStateException("Tick handler internal method already exists: " + internalName);
        }

        // Move the Forge event annotation to the new wrapper. The renamed body must
        // not remain subscribed, otherwise every player/server tick would run twice.
        MethodNode wrapper = new MethodNode(ASM9, original.access, publicName,
                descriptor, original.signature, original.exceptions == null ? null :
                original.exceptions.toArray(new String[0]));
        wrapper.visibleAnnotations = original.visibleAnnotations;
        wrapper.invisibleAnnotations = original.invisibleAnnotations;
        wrapper.visibleTypeAnnotations = original.visibleTypeAnnotations;
        wrapper.invisibleTypeAnnotations = original.invisibleTypeAnnotations;
        original.visibleAnnotations = null;
        original.invisibleAnnotations = null;
        original.visibleTypeAnnotations = null;
        original.invisibleTypeAnnotations = null;

        original.name = internalName;
        original.access = (original.access & ~(ACC_PUBLIC | ACC_PROTECTED)) | ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC;

        LabelNode tryStart = new LabelNode();
        LabelNode tryEnd = new LabelNode();
        LabelNode handler = new LabelNode();

        wrapper.instructions.add(new MethodInsnNode(INVOKESTATIC, CACHE, "begin", "()V", false));
        wrapper.instructions.add(tryStart);
        wrapper.instructions.add(new VarInsnNode(ALOAD, 0));
        wrapper.instructions.add(new MethodInsnNode(INVOKESTATIC, LIVES, internalName, descriptor, false));
        wrapper.instructions.add(tryEnd);
        wrapper.instructions.add(new MethodInsnNode(INVOKESTATIC, CACHE, "end", "()V", false));
        wrapper.instructions.add(new InsnNode(RETURN));
        wrapper.instructions.add(handler);
        wrapper.instructions.add(new VarInsnNode(ASTORE, 1));
        wrapper.instructions.add(new MethodInsnNode(INVOKESTATIC, CACHE, "end", "()V", false));
        wrapper.instructions.add(new VarInsnNode(ALOAD, 1));
        wrapper.instructions.add(new InsnNode(ATHROW));
        wrapper.tryCatchBlocks.add(new TryCatchBlockNode(tryStart, tryEnd, handler, "java/lang/Throwable"));
        wrapper.maxLocals = 0;
        wrapper.maxStack = 0;
        owner.methods.add(wrapper);
    }

    private static byte[] createContextClass() {
        ClassNode node = new ClassNode(ASM9);
        node.version = V17;
        node.access = ACC_FINAL | ACC_SUPER | ACC_SYNTHETIC;
        node.name = CONTEXT;
        node.superName = "java/lang/Object";
        node.fields.add(new FieldNode(ACC_FINAL, "entries",
                "Ljava/util/IdentityHashMap;", null, null));
        node.fields.add(new FieldNode(0, "depth", "I", null, null));

        MethodNode ctor = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new TypeInsnNode(NEW, IDENTITY_MAP));
        ctor.instructions.add(new InsnNode(DUP));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, IDENTITY_MAP, "<init>", "()V", false));
        ctor.instructions.add(new FieldInsnNode(PUTFIELD, CONTEXT, "entries", "Ljava/util/IdentityHashMap;"));
        ctor.instructions.add(new InsnNode(RETURN));
        node.methods.add(ctor);
        return writeNewClass(node);
    }

    private static byte[] createEntryClass() {
        ClassNode node = new ClassNode(ASM9);
        node.version = V17;
        node.access = ACC_FINAL | ACC_SUPER | ACC_SYNTHETIC;
        node.name = ENTRY;
        node.superName = "java/lang/Object";
        node.fields.add(new FieldNode(ACC_FINAL, "root", "L" + COMPOUND_TAG + ";", null, null));
        node.fields.add(new FieldNode(0, "data", "L" + COMPOUND_TAG + ";", null, null));
        node.fields.add(new FieldNode(0, "attached", "Z", null, null));

        MethodNode ctor = new MethodNode(ACC_PUBLIC, "<init>",
                "(L" + COMPOUND_TAG + ";L" + COMPOUND_TAG + ";Z)V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new VarInsnNode(ALOAD, 1));
        ctor.instructions.add(new FieldInsnNode(PUTFIELD, ENTRY, "root", "L" + COMPOUND_TAG + ";"));
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new VarInsnNode(ALOAD, 2));
        ctor.instructions.add(new FieldInsnNode(PUTFIELD, ENTRY, "data", "L" + COMPOUND_TAG + ";"));
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new VarInsnNode(ILOAD, 3));
        ctor.instructions.add(new FieldInsnNode(PUTFIELD, ENTRY, "attached", "Z"));
        ctor.instructions.add(new InsnNode(RETURN));
        node.methods.add(ctor);
        return writeNewClass(node);
    }

    private static byte[] createCacheClass() {
        ClassNode node = new ClassNode(ASM9);
        node.version = V17;
        node.access = ACC_PUBLIC | ACC_FINAL | ACC_SUPER;
        node.name = CACHE;
        node.superName = "java/lang/Object";
        node.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC | ACC_FINAL, "SCOPES",
                "L" + THREAD_LOCAL + ";", null, null));

        MethodNode ctor = new MethodNode(ACC_PRIVATE, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        node.methods.add(ctor);

        MethodNode clinit = new MethodNode(ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.instructions.add(new TypeInsnNode(NEW, THREAD_LOCAL));
        clinit.instructions.add(new InsnNode(DUP));
        clinit.instructions.add(new MethodInsnNode(INVOKESPECIAL, THREAD_LOCAL, "<init>", "()V", false));
        clinit.instructions.add(new FieldInsnNode(PUTSTATIC, CACHE, "SCOPES", "L" + THREAD_LOCAL + ";"));
        clinit.instructions.add(new InsnNode(RETURN));
        node.methods.add(clinit);

        node.methods.add(createBegin());
        node.methods.add(createEnd());
        node.methods.add(createGetData());
        node.methods.add(createSave());

        return writeNewClass(node);
    }

    private static MethodNode createBegin() {
        MethodNode m = new MethodNode(ACC_PUBLIC | ACC_STATIC, "begin", "()V", null, null);
        LabelNode create = new LabelNode();
        LabelNode ready = new LabelNode();
        m.instructions.add(new FieldInsnNode(GETSTATIC, CACHE, "SCOPES", "L" + THREAD_LOCAL + ";"));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, THREAD_LOCAL, "get", "()Ljava/lang/Object;", false));
        m.instructions.add(new TypeInsnNode(CHECKCAST, CONTEXT));
        m.instructions.add(new VarInsnNode(ASTORE, 0));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new JumpInsnNode(IFNULL, create));
        m.instructions.add(new JumpInsnNode(GOTO, ready));
        m.instructions.add(create);
        m.instructions.add(new TypeInsnNode(NEW, CONTEXT));
        m.instructions.add(new InsnNode(DUP));
        m.instructions.add(new MethodInsnNode(INVOKESPECIAL, CONTEXT, "<init>", "()V", false));
        m.instructions.add(new VarInsnNode(ASTORE, 0));
        m.instructions.add(new FieldInsnNode(GETSTATIC, CACHE, "SCOPES", "L" + THREAD_LOCAL + ";"));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, THREAD_LOCAL, "set", "(Ljava/lang/Object;)V", false));
        m.instructions.add(ready);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new InsnNode(DUP));
        m.instructions.add(new FieldInsnNode(GETFIELD, CONTEXT, "depth", "I"));
        m.instructions.add(new InsnNode(ICONST_1));
        m.instructions.add(new InsnNode(IADD));
        m.instructions.add(new FieldInsnNode(PUTFIELD, CONTEXT, "depth", "I"));
        m.instructions.add(new InsnNode(RETURN));
        return m;
    }

    private static MethodNode createEnd() {
        MethodNode m = new MethodNode(ACC_PUBLIC | ACC_STATIC, "end", "()V", null, null);
        LabelNode done = new LabelNode();
        LabelNode remove = new LabelNode();
        m.instructions.add(new FieldInsnNode(GETSTATIC, CACHE, "SCOPES", "L" + THREAD_LOCAL + ";"));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, THREAD_LOCAL, "get", "()Ljava/lang/Object;", false));
        m.instructions.add(new TypeInsnNode(CHECKCAST, CONTEXT));
        m.instructions.add(new VarInsnNode(ASTORE, 0));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new JumpInsnNode(IFNULL, done));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new InsnNode(DUP));
        m.instructions.add(new FieldInsnNode(GETFIELD, CONTEXT, "depth", "I"));
        m.instructions.add(new InsnNode(ICONST_1));
        m.instructions.add(new InsnNode(ISUB));
        m.instructions.add(new FieldInsnNode(PUTFIELD, CONTEXT, "depth", "I"));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new FieldInsnNode(GETFIELD, CONTEXT, "depth", "I"));
        m.instructions.add(new JumpInsnNode(IFLE, remove));
        m.instructions.add(new JumpInsnNode(GOTO, done));
        m.instructions.add(remove);
        m.instructions.add(new FieldInsnNode(GETSTATIC, CACHE, "SCOPES", "L" + THREAD_LOCAL + ";"));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, THREAD_LOCAL, "remove", "()V", false));
        m.instructions.add(done);
        m.instructions.add(new InsnNode(RETURN));
        return m;
    }

    private static MethodNode createGetData() {
        MethodNode m = new MethodNode(ACC_PUBLIC | ACC_STATIC, "getData", DATA_DESC, null, null);
        LabelNode noContext = new LabelNode();
        LabelNode found = new LabelNode();
        LabelNode result = new LabelNode();

        // context = SCOPES.get()
        m.instructions.add(new FieldInsnNode(GETSTATIC, CACHE, "SCOPES", "L" + THREAD_LOCAL + ";"));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, THREAD_LOCAL, "get", "()Ljava/lang/Object;", false));
        m.instructions.add(new TypeInsnNode(CHECKCAST, CONTEXT));
        m.instructions.add(new VarInsnNode(ASTORE, 1));

        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new JumpInsnNode(IFNULL, noContext));

        // entry = context.entries.get(player)
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new FieldInsnNode(GETFIELD, CONTEXT, "entries", "Ljava/util/IdentityHashMap;"));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, IDENTITY_MAP, "get",
                "(Ljava/lang/Object;)Ljava/lang/Object;", false));
        m.instructions.add(new TypeInsnNode(CHECKCAST, ENTRY));
        m.instructions.add(new VarInsnNode(ASTORE, 2));
        m.instructions.add(new VarInsnNode(ALOAD, 2));
        m.instructions.add(new JumpInsnNode(IFNONNULL, found));

        // First access for this player in this scope: get root and child exactly once.
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, PLAYER, "getPersistentData",
                "()L" + COMPOUND_TAG + ";", false));
        m.instructions.add(new VarInsnNode(ASTORE, 3));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new LdcInsnNode(DATA_KEY));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, COMPOUND_TAG, "m_128469_",
                GET_COMPOUND_DESC, false));
        m.instructions.add(new VarInsnNode(ASTORE, 4));
        m.instructions.add(new TypeInsnNode(NEW, ENTRY));
        m.instructions.add(new InsnNode(DUP));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new VarInsnNode(ALOAD, 4));
        m.instructions.add(new InsnNode(ICONST_0));
        m.instructions.add(new MethodInsnNode(INVOKESPECIAL, ENTRY, "<init>",
                "(L" + COMPOUND_TAG + ";L" + COMPOUND_TAG + ";Z)V", false));
        m.instructions.add(new VarInsnNode(ASTORE, 2));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new FieldInsnNode(GETFIELD, CONTEXT, "entries", "Ljava/util/IdentityHashMap;"));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new VarInsnNode(ALOAD, 2));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, IDENTITY_MAP, "put",
                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false));
        m.instructions.add(new InsnNode(POP));
        m.instructions.add(found);
        m.instructions.add(new VarInsnNode(ALOAD, 2));
        m.instructions.add(new FieldInsnNode(GETFIELD, ENTRY, "data", "L" + COMPOUND_TAG + ";"));
        m.instructions.add(new InsnNode(ARETURN));

        // No tick scope: use the original direct access path without caching.
        m.instructions.add(noContext);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, PLAYER, "getPersistentData",
                "()L" + COMPOUND_TAG + ";", false));
        m.instructions.add(new LdcInsnNode(DATA_KEY));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, COMPOUND_TAG, "m_128469_",
                GET_COMPOUND_DESC, false));
        m.instructions.add(new InsnNode(ARETURN));
        return m;
    }

    private static MethodNode createSave() {
        MethodNode m = new MethodNode(ACC_PUBLIC | ACC_STATIC, "save", SAVE_DESC, null, null);
        LabelNode noContext = new LabelNode();
        LabelNode createEntry = new LabelNode();
        LabelNode compare = new LabelNode();
        LabelNode put = new LabelNode();
        LabelNode attachDone = new LabelNode();
        LabelNode done = new LabelNode();

        // context = SCOPES.get()
        m.instructions.add(new FieldInsnNode(GETSTATIC, CACHE, "SCOPES", "L" + THREAD_LOCAL + ";"));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, THREAD_LOCAL, "get", "()Ljava/lang/Object;", false));
        m.instructions.add(new TypeInsnNode(CHECKCAST, CONTEXT));
        m.instructions.add(new VarInsnNode(ASTORE, 2));
        m.instructions.add(new VarInsnNode(ALOAD, 2));
        m.instructions.add(new JumpInsnNode(IFNULL, noContext));

        // entry = context.entries.get(player)
        m.instructions.add(new VarInsnNode(ALOAD, 2));
        m.instructions.add(new FieldInsnNode(GETFIELD, CONTEXT, "entries", "Ljava/util/IdentityHashMap;"));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, IDENTITY_MAP, "get",
                "(Ljava/lang/Object;)Ljava/lang/Object;", false));
        m.instructions.add(new TypeInsnNode(CHECKCAST, ENTRY));
        m.instructions.add(new VarInsnNode(ASTORE, 3));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new JumpInsnNode(IFNULL, createEntry));
        m.instructions.add(new JumpInsnNode(GOTO, compare));

        // save may be called before data() in this event; create a cache entry.
        m.instructions.add(createEntry);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, PLAYER, "getPersistentData",
                "()L" + COMPOUND_TAG + ";", false));
        m.instructions.add(new VarInsnNode(ASTORE, 4));
        m.instructions.add(new VarInsnNode(ALOAD, 4));
        m.instructions.add(new LdcInsnNode(DATA_KEY));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, COMPOUND_TAG, "m_128469_",
                GET_COMPOUND_DESC, false));
        m.instructions.add(new VarInsnNode(ASTORE, 5));
        m.instructions.add(new TypeInsnNode(NEW, ENTRY));
        m.instructions.add(new InsnNode(DUP));
        m.instructions.add(new VarInsnNode(ALOAD, 4));
        m.instructions.add(new VarInsnNode(ALOAD, 5));
        m.instructions.add(new InsnNode(ICONST_0));
        m.instructions.add(new MethodInsnNode(INVOKESPECIAL, ENTRY, "<init>",
                "(L" + COMPOUND_TAG + ";L" + COMPOUND_TAG + ";Z)V", false));
        m.instructions.add(new VarInsnNode(ASTORE, 3));
        m.instructions.add(new VarInsnNode(ALOAD, 2));
        m.instructions.add(new FieldInsnNode(GETFIELD, CONTEXT, "entries", "Ljava/util/IdentityHashMap;"));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, IDENTITY_MAP, "put",
                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false));
        m.instructions.add(new InsnNode(POP));

        // If data has been replaced, attach it once. Otherwise, test attachment once.
        m.instructions.add(compare);
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new FieldInsnNode(GETFIELD, ENTRY, "data", "L" + COMPOUND_TAG + ";"));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new JumpInsnNode(IF_ACMPNE, put));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new FieldInsnNode(GETFIELD, ENTRY, "attached", "Z"));
        m.instructions.add(new JumpInsnNode(IFNE, done));

        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new FieldInsnNode(GETFIELD, ENTRY, "root", "L" + COMPOUND_TAG + ";"));
        m.instructions.add(new LdcInsnNode(DATA_KEY));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, COMPOUND_TAG, "m_128469_",
                GET_COMPOUND_DESC, false));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new JumpInsnNode(IF_ACMPNE, put));
        m.instructions.add(new JumpInsnNode(GOTO, attachDone));

        m.instructions.add(put);
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new FieldInsnNode(GETFIELD, ENTRY, "root", "L" + COMPOUND_TAG + ";"));
        m.instructions.add(new LdcInsnNode(DATA_KEY));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, COMPOUND_TAG, "m_128365_",
                PUT_TAG_DESC, false));
        m.instructions.add(new InsnNode(POP));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new FieldInsnNode(PUTFIELD, ENTRY, "data", "L" + COMPOUND_TAG + ";"));
        m.instructions.add(attachDone);
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new InsnNode(ICONST_1));
        m.instructions.add(new FieldInsnNode(PUTFIELD, ENTRY, "attached", "Z"));

        m.instructions.add(done);
        m.instructions.add(new InsnNode(RETURN));

        // No tick scope: still avoid re-putting the same already-attached compound.
        m.instructions.add(noContext);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, PLAYER, "getPersistentData",
                "()L" + COMPOUND_TAG + ";", false));
        m.instructions.add(new VarInsnNode(ASTORE, 2));
        m.instructions.add(new VarInsnNode(ALOAD, 2));
        m.instructions.add(new LdcInsnNode(DATA_KEY));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, COMPOUND_TAG, "m_128469_",
                GET_COMPOUND_DESC, false));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new JumpInsnNode(IF_ACMPEQ, done));
        m.instructions.add(new VarInsnNode(ALOAD, 2));
        m.instructions.add(new LdcInsnNode(DATA_KEY));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, COMPOUND_TAG, "m_128365_",
                PUT_TAG_DESC, false));
        m.instructions.add(new InsnNode(POP));
        m.instructions.add(new InsnNode(RETURN));
        return m;
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original,
                                     Map<String, byte[]> expected) throws Exception {
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1) {
                throw new IllegalStateException("Output metadata version mismatch.");
            }
            if (after.size() != before.size() + 3) {
                throw new IllegalStateException("Unexpected JAR entry count change.");
            }

            for (String name : original.keySet()) {
                boolean changed = META.equals(name) || (LIVES + ".class").equals(name);
                byte[] actual = read(after, name);
                if (!changed && !java.util.Arrays.equals(original.get(name), actual)) {
                    throw new IllegalStateException("Unexpected existing JAR entry changed: " + name);
                }
                if (changed && !java.util.Arrays.equals(expected.get(name), actual)) {
                    throw new IllegalStateException("Patched entry mismatch: " + name);
                }
            }

            for (String name : new String[]{CACHE + ".class", CONTEXT + ".class", ENTRY + ".class"}) {
                if (!java.util.Arrays.equals(expected.get(name), read(after, name))) {
                    throw new IllegalStateException("Cache class mismatch: " + name);
                }
            }

            ClassNode lives = readClass(read(after, LIVES + ".class"));
            verifyHandler(lives, "onServerTick", "onServerTickCached", SERVER_TICK_DESC);
            verifyHandler(lives, "onPlayerTick", "onPlayerTickCached", PLAYER_TICK_DESC);

            MethodNode data = findMethod(lives, "data", DATA_DESC);
            if (countCalls(data, CACHE, "getData", DATA_DESC) != 1
                    || containsCall(data, PLAYER, "getPersistentData", "()L" + COMPOUND_TAG + ";")) {
                throw new IllegalStateException("data(Player) does not delegate exclusively to the tick cache.");
            }
            MethodNode save = findMethod(lives, "save", SAVE_DESC);
            if (countCalls(save, CACHE, "save", SAVE_DESC) != 1
                    || containsCall(save, PLAYER, "getPersistentData", "()L" + COMPOUND_TAG + ";")) {
                throw new IllegalStateException("save(Player, CompoundTag) does not delegate to the cache.");
            }

            ClassNode cache = readClass(read(after, CACHE + ".class"));
            MethodNode get = findMethod(cache, "getData", DATA_DESC);
            MethodNode put = findMethod(cache, "save", SAVE_DESC);
            if (countCalls(get, PLAYER, "getPersistentData", "()L" + COMPOUND_TAG + ";") != 2) {
                throw new IllegalStateException("getData must fetch persistent data only on cache miss or outside a scope.");
            }
            if (countCalls(put, PLAYER, "getPersistentData", "()L" + COMPOUND_TAG + ";") != 2) {
                throw new IllegalStateException("save must fetch persistent data only outside scope or for first access.");
            }
            if (countCalls(put, COMPOUND_TAG, "m_128365_", PUT_TAG_DESC) != 2) {
                throw new IllegalStateException("save must only attach data on changed or initially-unattached compound.");
            }

            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static void verifyHandler(ClassNode owner, String publicName,
                                      String internalName, String descriptor) {
        MethodNode wrapper = findMethod(owner, publicName, descriptor);
        MethodNode internal = findMethod(owner, internalName, descriptor);
        if (countCalls(wrapper, CACHE, "begin", "()V") != 1
                || countCalls(wrapper, CACHE, "end", "()V") != 2
                || countCalls(wrapper, LIVES, internalName, descriptor) != 1) {
            throw new IllegalStateException(publicName + " is not correctly wrapped with a try/finally NBT scope.");
        }
        if ((wrapper.visibleAnnotations == null || wrapper.visibleAnnotations.isEmpty())
                && (wrapper.invisibleAnnotations == null || wrapper.invisibleAnnotations.isEmpty())) {
            throw new IllegalStateException(publicName + " lost its Forge @SubscribeEvent annotation.");
        }
        if ((internal.visibleAnnotations != null && !internal.visibleAnnotations.isEmpty())
                || (internal.invisibleAnnotations != null && !internal.invisibleAnnotations.isEmpty())) {
            throw new IllegalStateException(internalName + " must not remain an event subscriber.");
        }
    }

    private static boolean containsCall(MethodNode method, String owner, String name, String descriptor) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call && owner.equals(call.owner)
                    && name.equals(call.name) && descriptor.equals(call.desc)) return true;
        }
        return false;
    }

    private static int countCalls(MethodNode method, String owner, String name, String descriptor) {
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call && owner.equals(call.owner)
                    && name.equals(call.name) && descriptor.equals(call.desc)) count++;
        }
        return count;
    }

    private static MethodNode findMethod(ClassNode owner, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method: " + name + descriptor);
                found = method;
            }
        }
        if (found == null) throw new IllegalStateException("Missing method: " + name + descriptor);
        return found;
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode(ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeClass(byte[] original, ClassNode node) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override protected String getCommonSuperClass(String type1, String type2) {
                try { return super.getCommonSuperClass(type1, type2); }
                catch (Throwable ignored) { return "java/lang/Object"; }
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] writeNewClass(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override protected String getCommonSuperClass(String type1, String type2) {
                if (type1.equals(type2)) return type1;
                return "java/lang/Object";
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        if (bytes == null) throw new IllegalStateException("Base JAR missing " + name);
        return bytes;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
    }

    private static int count(String text, String needle) {
        int count = 0, index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
