package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher141 {
    private static final String META = "META-INF/mods.toml";
    private static final String SETTINGS = "com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String CORE = "com/maniacgamemod/ManiacGameMod.class";
    private static final String HOOK = "com/maniacgamemod/client/ManiacPreviewModelHooks.class";
    private static final String SKIN_OWNER = "com/maniacgamemod/client/ManiacPatchHelpers";
    private static final String HOOK_OWNER = "com/maniacgamemod/client/ManiacPreviewModelHooks";

    private ManiacJarPatcher141() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base = Path.of(args[0]), patch = Path.of(args[1]), output = Path.of(args[2]);
        byte[] replacementHook = readEntry(patch, HOOK);
        output.toAbsolutePath().getParent().toFile().mkdirs();

        byte[] originalCore;
        try (JarFile source = new JarFile(base.toFile())) {
            String metadata = new String(read(source, META), java.nio.charset.StandardCharsets.UTF_8);
            if (!metadata.contains("version=\"1.0.139\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.139 base JAR");
            }
            originalCore = read(source, CORE);
            for (String texture : new String[]{
                    "assets/maniacgamemod/textures/entity/jason_skin.png",
                    "assets/maniacgamemod/textures/entity/scream_skin.png",
                    "assets/maniacgamemod/textures/entity/yeti_skin.png"}) {
                if (source.getEntry(texture) == null) throw new IllegalStateException("Missing killer skin: " + texture);
            }
        }

        int mappingCalls = 0;
        int texturePrepareCalls = 0;
        Set<String> written = new HashSet<>();
        try (JarFile source = new JarFile(base.toFile());
             JarOutputStream destination = new JarOutputStream(Files.newOutputStream(output))) {
            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                byte[] data = read(source, name);

                if (name.equals(META)) {
                    String metadata = new String(data, java.nio.charset.StandardCharsets.UTF_8);
                    String oldVersion = "version=" + '"' + "1.0.139" + '"';
                    String newVersion = "version=" + '"' + "1.0.141" + '"';
                    data = metadata.replace(oldVersion, newVersion).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if (name.equals(SETTINGS)) {
                    ClassNode node = readClass(data);
                    MethodNode preview = findPreviewMethod(node);
                    mappingCalls = replaceSkinPathMapping(preview);
                    texturePrepareCalls = injectTexturePreparation(preview);
                    data = writeClass(node);
                } else if (name.equals(HOOK)) {
                    // The hook is replaced with a source version that owns explicit texture paths.
                    continue;
                }
                put(destination, name, data, old.getTime(), written);
            }
            put(destination, HOOK, replacementHook, -1L, written);
        }

        if (mappingCalls != 1) throw new IllegalStateException("Expected exactly one skin-path call replacement; found " + mappingCalls);
        if (texturePrepareCalls != 1) throw new IllegalStateException("Expected exactly one preview texture registration call; found " + texturePrepareCalls);

        try (JarFile result = new JarFile(output.toFile())) {
            String metadata = new String(read(result, META), java.nio.charset.StandardCharsets.UTF_8);
            if (!metadata.contains("version=\"1.0.141\"")) throw new IllegalStateException("Output metadata version mismatch");
            if (!java.util.Arrays.equals(originalCore, read(result, CORE))) {
                throw new IllegalStateException("Main gameplay bytecode changed unexpectedly");
            }
            if (result.getEntry(SETTINGS) == null || result.getEntry(HOOK) == null) {
                throw new IllegalStateException("Patched settings class or preview hook missing");
            }
            for (String texture : new String[]{
                    "assets/maniacgamemod/textures/entity/jason_skin.png",
                    "assets/maniacgamemod/textures/entity/scream_skin.png",
                    "assets/maniacgamemod/textures/entity/yeti_skin.png"}) {
                if (result.getEntry(texture) == null) throw new IllegalStateException("Output skin texture missing: " + texture);
            }
            Enumeration<JarEntry> entries = result.entries();
            while (entries.hasMoreElements()) {
                try (var in = result.getInputStream(entries.nextElement())) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
        }
        System.out.println("PASS: explicit Jason/Scream/Yeti texture paths and local texture registration injected; core gameplay bytecode preserved exactly.");
    }

    private static MethodNode findPreviewMethod(ClassNode node) {
        for (MethodNode method : node.methods) {
            if (method.name.equals("renderManiacPreviewModel")
                    && method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIF)Z")) {
                return method;
            }
        }
        throw new IllegalStateException("Maniac settings preview method not found");
    }

    private static int replaceSkinPathMapping(MethodNode method) {
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC) continue;
            if (call.owner.equals(SKIN_OWNER) && call.name.equals("skinPath")
                    && call.desc.equals("(I)Ljava/lang/String;")) {
                call.owner = HOOK_OWNER;
                call.name = "skinPath";
                count++;
            }
        }
        return count;
    }

    private static int injectTexturePreparation(MethodNode method) {
        int textureSlot = -1;
        if (method.localVariables != null) {
            for (LocalVariableNode local : method.localVariables) {
                if (local.name.equals("texture")
                        && local.desc.equals("Lnet/minecraft/resources/ResourceLocation;")) {
                    textureSlot = local.index;
                    break;
                }
            }
        }
        if (textureSlot < 0) {
            // Fallback to the local that receives the new ResourceLocation
            // immediately after its constructor call if debug names were stripped.
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode call)
                        || call.getOpcode() != Opcodes.INVOKESPECIAL
                        || !call.owner.equals("net/minecraft/resources/ResourceLocation")
                        || !call.name.equals("<init>")
                        || !call.desc.equals("(Ljava/lang/String;Ljava/lang/String;)V")) continue;
                AbstractInsnNode next = nextCode(insn);
                if (next instanceof VarInsnNode store && store.getOpcode() == Opcodes.ASTORE) {
                    textureSlot = store.var;
                    break;
                }
            }
        }
        if (textureSlot < 0) throw new IllegalStateException("ResourceLocation texture local not found in preview");

        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
            AbstractInsnNode next = insn.getNext();
            if (insn instanceof MethodInsnNode call
                    && call.getOpcode() == Opcodes.INVOKESTATIC
                    && call.owner.equals("com/maniacgamemod/client/ManiacSkinIntegration")
                    && call.name.equals("preview")) {
                InsnList prepare = new InsnList();
                prepare.add(new VarInsnNode(Opcodes.ALOAD, textureSlot));
                prepare.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK_OWNER,
                        "prepareSkinTexture", "(Lnet/minecraft/resources/ResourceLocation;)V", false));
                method.instructions.insertBefore(insn, prepare);
                count++;
                break;
            }
            insn = next;
        }
        return count;
    }

    private static byte[] readEntry(Path jarPath, String name) throws Exception {
        try (JarFile jar = new JarFile(jarPath.toFile())) { return read(jar, name); }
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
    }

    private static ClassNode readClass(byte[] data) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(data).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeClass(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static AbstractInsnNode nextCode(AbstractInsnNode node) {
        AbstractInsnNode current = node == null ? null : node.getNext();
        while (current != null && (current instanceof LabelNode
                || current instanceof LineNumberNode
                || current instanceof FrameNode)) {
            current = current.getNext();
        }
        return current;
    }

    private static void put(JarOutputStream destination, String name, byte[] data,
                            long time, Set<String> written) throws Exception {
        if (!written.add(name)) throw new IllegalStateException("Duplicate JAR entry: " + name);
        JarEntry entry = new JarEntry(name);
        if (time >= 0L) entry.setTime(time);
        destination.putNextEntry(entry);
        destination.write(data);
        destination.closeEntry();
    }
}
