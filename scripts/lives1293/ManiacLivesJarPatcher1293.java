package com.nikita.maniaclives.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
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

public final class ManiacLivesJarPatcher1293 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String BASE_VERSION = "1.2.92";
    private static final String NEW_VERSION = "1.2.93";
    private static final String BASE_SHA = "928aa6f9638484e9fc6081791c708b401d35f65c43490761fb8c61d440212efd";

    private static final String ADDON = "com/nikita/maniaclives/ManiacLivesAddon";
    private static final String LIVES_HANDLER = "com/nikita/maniaclives/LivesHandler";
    private static final String EVENT = "net/minecraftforge/event/entity/player/PlayerEvent$PlayerLoggedOutEvent";
    private static final String PLAYER = "net/minecraft/world/entity/player/Player";
    private static final String ENTITY = "net/minecraft/world/entity/Entity";
    private static final String UUID_DESC = "()Ljava/util/UUID;";
    private static final String CLEAR_DESC = "(Ljava/util/UUID;)V";
    private static final String SUBSCRIBE_DESC = "Lnet/minecraftforge/eventbus/api/SubscribeEvent;";
    private static final String REGISTER_DESC = "(Ljava/lang/Object;)V";

    private static final Set<String> EXPECTED_CACHES = Set.of(
            "LAST_LIVES_SYNC", "LAST_PROGRESSION_SYNC", "LAST_TAB_SYNC");

    private ManiacLivesJarPatcher1293() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("base-lives.jar output.jar");

        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        byte[] baseBytes = Files.readAllBytes(base);
        String sha = hex(MessageDigest.getInstance("SHA-256").digest(baseBytes));
        if (!BASE_SHA.equals(sha)) {
            throw new IllegalStateException("Base JAR SHA-256 mismatch. Expected " + BASE_SHA + ", got " + sha);
        }

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + BASE_VERSION + "\"") != 1
                    || !meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Expected exact Maniac Lives " + BASE_VERSION
                        + " requiring MANIAC 1.0.149+.");
            }

            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        String addonEntry = ADDON + ".class";
        byte[] source = require(original, addonEntry);
        ClassNode addon = readClass(source);

        if (findMethodOrNull(addon, "onPlayerLoggedOut",
                "(L" + EVENT + ";)V") != null) {
            throw new IllegalStateException("Player logout handler already exists in base class.");
        }

        MethodNode clear = findMethod(addon, "clearSyncCache", CLEAR_DESC);
        verifyCacheFieldsAndClearMethod(addon, clear);
        addLogoutHandler(addon);
        int registrations = registerAddonClass(addon);
        if (registrations != 1) {
            throw new IllegalStateException("Expected exactly one static event-bus registration, found "
                    + registrations);
        }

        byte[] patchedAddon = writeClass(source, addon);
        result.put(addonEntry, patchedAddon);

        String meta = new String(result.get(META), StandardCharsets.UTF_8);
        String updatedMeta = meta.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        if (updatedMeta.equals(meta) || count(updatedMeta, "version=\"" + NEW_VERSION + "\"") != 1) {
            throw new IllegalStateException("Could not update mods.toml version.");
        }
        result.put(META, updatedMeta.getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                if (!entry.getKey().endsWith("/")) out.write(entry.getValue());
                out.closeEntry();
            }
        }

        verifyOutput(base, output, original);
        System.out.println("PASS: PlayerEvent.PlayerLoggedOutEvent is subscribed on MinecraftForge.EVENT_BUS.");
        System.out.println("PASS: logout handler delegates to clearSyncCache(UUID).");
        System.out.println("PASS: LAST_LIVES_SYNC, LAST_PROGRESSION_SYNC and LAST_TAB_SYNC are removed for the departing UUID.");
        System.out.println("PASS: only ManiacLivesAddon.class and META-INF/mods.toml changed; all other JAR entries are byte-preserved.");
    }

    private static void addLogoutHandler(ClassNode owner) {
        MethodNode method = new MethodNode(ACC_PUBLIC | ACC_STATIC,
                "onPlayerLoggedOut", "(L" + EVENT + ";)V", null, null);
        method.visibleAnnotations = new ArrayList<>();
        method.visibleAnnotations.add(new AnnotationNode(SUBSCRIBE_DESC));

        method.instructions.add(new VarInsnNode(ALOAD, 0));
        method.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, EVENT,
                "getEntity", "()L" + PLAYER + ";", false));
        method.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, ENTITY,
                "m_20148_", UUID_DESC, false));
        method.instructions.add(new MethodInsnNode(INVOKESTATIC, ADDON,
                "clearSyncCache", CLEAR_DESC, false));
        method.instructions.add(new InsnNode(RETURN));
        owner.methods.add(method);
    }

    private static int registerAddonClass(ClassNode owner) {
        MethodNode ctor = findMethod(owner, "<init>", "()V");
        int livesHandlerRegistrations = 0;
        int addonRegistrations = 0;

        for (AbstractInsnNode insn = ctor.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof MethodInsnNode call)
                    || call.getOpcode() != INVOKEINTERFACE
                    || !"net/minecraftforge/eventbus/api/IEventBus".equals(call.owner)
                    || !"register".equals(call.name)
                    || !REGISTER_DESC.equals(call.desc)) {
                continue;
            }

            AbstractInsnNode classLiteral = previousReal(call);
            if (!(classLiteral instanceof LdcInsnNode ldc) || !(ldc.cst instanceof Type type)) continue;

            if (Type.getObjectType(LIVES_HANDLER).equals(type)) livesHandlerRegistrations++;
            if (Type.getObjectType(ADDON).equals(type)) addonRegistrations++;
        }

        if (livesHandlerRegistrations != 1) {
            throw new IllegalStateException("Expected the existing LivesHandler class registration exactly once, found "
                    + livesHandlerRegistrations);
        }
        if (addonRegistrations != 0) {
            throw new IllegalStateException("ManiacLivesAddon class is already registered.");
        }

        AbstractInsnNode target = null;
        for (AbstractInsnNode insn = ctor.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof MethodInsnNode call)
                    || call.getOpcode() != INVOKEINTERFACE
                    || !"net/minecraftforge/eventbus/api/IEventBus".equals(call.owner)
                    || !"register".equals(call.name)
                    || !REGISTER_DESC.equals(call.desc)) continue;

            AbstractInsnNode classLiteral = previousReal(call);
            if (classLiteral instanceof LdcInsnNode ldc
                    && Type.getObjectType(LIVES_HANDLER).equals(ldc.cst)) {
                target = call;
                break;
            }
        }
        if (target == null) throw new IllegalStateException("Could not locate LivesHandler event registration.");

        InsnList registration = new InsnList();
        registration.add(new FieldInsnNode(GETSTATIC, "net/minecraftforge/common/MinecraftForge",
                "EVENT_BUS", "Lnet/minecraftforge/eventbus/api/IEventBus;"));
        registration.add(new LdcInsnNode(Type.getObjectType(ADDON)));
        registration.add(new MethodInsnNode(INVOKEINTERFACE,
                "net/minecraftforge/eventbus/api/IEventBus", "register", REGISTER_DESC, true));
        ctor.instructions.insert(target, registration);
        return 1;
    }

    private static void verifyCacheFieldsAndClearMethod(ClassNode owner, MethodNode clear) {
        Set<String> mapFields = new HashSet<>();
        for (FieldNode field : owner.fields) {
            if ((field.access & ACC_STATIC) != 0 && "Ljava/util/Map;".equals(field.desc)) {
                mapFields.add(field.name);
            }
        }
        if (!mapFields.equals(EXPECTED_CACHES)) {
            throw new IllegalStateException("Unexpected static Map fields in ManiacLivesAddon: " + mapFields);
        }

        Set<String> removed = new HashSet<>();
        int removeCalls = 0;
        for (AbstractInsnNode insn = clear.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field
                    && field.getOpcode() == GETSTATIC
                    && ADDON.equals(field.owner)
                    && EXPECTED_CACHES.contains(field.name)) {
                removed.add(field.name);
            }
            if (insn instanceof MethodInsnNode call
                    && call.getOpcode() == INVOKEINTERFACE
                    && "java/util/Map".equals(call.owner)
                    && "remove".equals(call.name)
                    && "(Ljava/lang/Object;)Ljava/lang/Object;".equals(call.desc)) {
                removeCalls++;
            }
        }
        if (!removed.equals(EXPECTED_CACHES) || removeCalls != 3) {
            throw new IllegalStateException("clearSyncCache(UUID) does not remove all three per-player caches. "
                    + "Fields=" + removed + ", Map.remove calls=" + removeCalls);
        }
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original) throws Exception {
        Set<String> changed = Set.of(META, ADDON + ".class");
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            if (after.size() != before.size()) {
                throw new IllegalStateException("Unexpected JAR entry count change: "
                        + before.size() + " -> " + after.size());
            }

            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1
                    || !meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Output version/dependency metadata mismatch.");
            }

            for (String name : original.keySet()) {
                byte[] actual = read(after, name);
                if (!changed.contains(name) && !Arrays.equals(original.get(name), actual)) {
                    throw new IllegalStateException("Unexpected JAR entry changed: " + name);
                }
            }

            ClassNode patched = readClass(read(after, ADDON + ".class"));
            MethodNode logout = findMethod(patched, "onPlayerLoggedOut", "(L" + EVENT + ";)V");
            boolean subscribed = logout.visibleAnnotations != null
                    && logout.visibleAnnotations.stream().anyMatch(a -> SUBSCRIBE_DESC.equals(a.desc));
            if (!subscribed) throw new IllegalStateException("Logout method is missing @SubscribeEvent.");

            boolean getPlayer = false;
            boolean getUuid = false;
            boolean clearCache = false;
            for (AbstractInsnNode insn = logout.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call) {
                    if (EVENT.equals(call.owner) && "getEntity".equals(call.name)
                            && ("()L" + PLAYER + ";").equals(call.desc)) getPlayer = true;
                    if (ENTITY.equals(call.owner) && "m_20148_".equals(call.name)
                            && UUID_DESC.equals(call.desc)) getUuid = true;
                    if (ADDON.equals(call.owner) && "clearSyncCache".equals(call.name)
                            && CLEAR_DESC.equals(call.desc)) clearCache = true;
                }
            }
            if (!getPlayer || !getUuid || !clearCache) {
                throw new IllegalStateException("Logout handler is missing player UUID extraction or cache cleanup.");
            }

            MethodNode ctor = findMethod(patched, "<init>", "()V");
            int addonRegistrations = 0;
            for (AbstractInsnNode insn = ctor.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && call.getOpcode() == INVOKEINTERFACE
                        && "net/minecraftforge/eventbus/api/IEventBus".equals(call.owner)
                        && "register".equals(call.name)
                        && REGISTER_DESC.equals(call.desc)) {
                    AbstractInsnNode literal = previousReal(call);
                    if (literal instanceof LdcInsnNode ldc && Type.getObjectType(ADDON).equals(ldc.cst)) {
                        addonRegistrations++;
                    }
                }
            }
            if (addonRegistrations != 1) {
                throw new IllegalStateException("ManiacLivesAddon is not registered exactly once on the Forge event bus.");
            }

            verifyCacheFieldsAndClearMethod(patched, findMethod(patched, "clearSyncCache", CLEAR_DESC));
            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static AbstractInsnNode previousReal(AbstractInsnNode insn) {
        AbstractInsnNode current = insn == null ? null : insn.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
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
            @Override protected String getCommonSuperClass(String type1, String type2) {
                try { return super.getCommonSuperClass(type1, type2); }
                catch (Throwable ignored) { return "java/lang/Object"; }
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static MethodNode findMethod(ClassNode owner, String name, String descriptor) {
        MethodNode method = findMethodOrNull(owner, name, descriptor);
        if (method == null) throw new IllegalStateException("Missing method: " + name + descriptor);
        return method;
    }

    private static MethodNode findMethodOrNull(ClassNode owner, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method: " + name + descriptor);
                found = method;
            }
        }
        return found;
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

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) s.append(String.format("%02x", b & 0xff));
        return s.toString();
    }
}
