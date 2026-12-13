package com.maniacgamemod.tools;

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

public final class PatchPreviewFieldNames142 {
    private static final String META = "META-INF/mods.toml";
    private static final String SETTINGS = "com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String CORE = "com/maniacgamemod/ManiacGameMod.class";
    private static final String OLD_VERSION = "1.0.141";
    private static final String NEW_VERSION = "1.0.142";
    private static final String PREVIEW_METHOD = "renderManiacPreviewModel";
    private static final String PREVIEW_DESC = "(Lnet/minecraft/client/gui/GuiGraphics;IIIIF)Z";

    private PatchPreviewFieldNames142() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchPreviewFieldNames142 base.jar output.jar");
        }
        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> originals = new HashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (!meta.contains("version=\"" + OLD_VERSION + "\"")) {
                throw new IllegalStateException("Expected MANIAC " + OLD_VERSION + " base");
            }
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                originals.put(entry.getName(), read(jar, entry.getName()));
            }
        }

        Map<String, byte[]> baseEntries = new HashMap<>(originals);
        byte[] settings = originals.get(SETTINGS);
        if (settings == null) throw new IllegalStateException("Missing settings screen class");
        PatchResult patched = patchSettingsClass(settings);
        originals.put(SETTINGS, patched.bytes);

        String meta = new String(originals.get(META), StandardCharsets.UTF_8);
        String oldVersionText = "version=\"" + OLD_VERSION + "\"";
        String newVersionText = "version=\"" + NEW_VERSION + "\"";
        if (count(meta, oldVersionText) != 1) {
            throw new IllegalStateException("Expected exactly one old mod version in mods.toml");
        }
        originals.put(META, meta.replace(oldVersionText, newVersionText).getBytes(StandardCharsets.UTF_8));

        Set<String> written = new HashSet<>();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : originals.entrySet()) {
                if (!written.add(entry.getKey())) {
                    throw new IllegalStateException("Duplicate JAR entry: " + entry.getKey());
                }
                JarEntry jarEntry = new JarEntry(entry.getKey());
                out.putNextEntry(jarEntry);
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        try (JarFile result = new JarFile(output.toFile())) {
            if (!new String(read(result, META), StandardCharsets.UTF_8).contains(newVersionText)) {
                throw new IllegalStateException("Output mod version mismatch");
            }
            PatchResult verified = patchSettingsClass(read(result, SETTINGS));
            if (verified.textureNameCount != 0 || verified.modelNameCount != 0) {
                throw new IllegalStateException("Old Mojang-mapped reflection field names remain");
            }
            if (verified.srgTextureCount != 1 || verified.srgModelCount != 1) {
                throw new IllegalStateException("Expected SRG reflection field names are missing");
            }
            if (!java.util.Arrays.equals(originals.get(CORE), read(result, CORE))) {
                throw new IllegalStateException("Main gameplay bytecode changed unexpectedly");
            }
            if (result.getEntry("assets/maniacgamemod/textures/entity/jason_skin.png") == null
                    || result.getEntry("assets/maniacgamemod/textures/entity/scream_skin.png") == null
                    || result.getEntry("assets/maniacgamemod/textures/entity/yeti_skin.png") == null) {
                throw new IllegalStateException("A local preview texture is missing");
            }
            if (!baseEntries.keySet().equals(originals.keySet())) {
                throw new IllegalStateException("JAR entry list changed unexpectedly");
            }
            for (String name : baseEntries.keySet()) {
                byte[] before = baseEntries.get(name);
                byte[] after = read(result, name);
                boolean allowedChange = name.equals(SETTINGS) || name.equals(META);
                if (allowedChange) {
                    if (java.util.Arrays.equals(before, after)) {
                        throw new IllegalStateException("Expected patched entry to change: " + name);
                    }
                } else if (!java.util.Arrays.equals(before, after)) {
                    throw new IllegalStateException("Unexpected JAR entry changed: " + name);
                }
            }
            Enumeration<JarEntry> entries = result.entries();
            while (entries.hasMoreElements()) {
                try (InputStream in = result.getInputStream(entries.nextElement())) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
        }

        System.out.println("PASS: PlayerInfo texture field now uses f_105299_.");
        System.out.println("PASS: PlayerInfo model field now uses f_105303_.");
        System.out.println("PASS: only ManiacSettingsScreen.class and mods.toml were changed.");
        System.out.println("PASS: ManiacGameMod.class and all other game logic are byte-for-byte unchanged.");
    }

    private static PatchResult patchSettingsClass(byte[] data) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(data).accept(node, 0);

        MethodNode target = null;
        for (MethodNode method : node.methods) {
            if (method.name.equals(PREVIEW_METHOD) && method.desc.equals(PREVIEW_DESC)) {
                target = method;
                break;
            }
        }
        if (target == null) throw new IllegalStateException("Preview render method not found");

        int textureName = 0;
        int modelName = 0;
        int srgTexture = 0;
        int srgModel = 0;
        for (AbstractInsnNode insn = target.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof LdcInsnNode ldc) || !(ldc.cst instanceof String value)) continue;
            if (value.equals("textureLocations")) {
                ldc.cst = "f_105299_";
                textureName++;
            } else if (value.equals("skinModel")) {
                ldc.cst = "f_105303_";
                modelName++;
            } else if (value.equals("f_105299_")) {
                srgTexture++;
            } else if (value.equals("f_105303_")) {
                srgModel++;
            }
        }

        if (textureName != 1 || modelName != 1 || srgTexture != 0 || srgModel != 0) {
            if (textureName == 0 && modelName == 0 && srgTexture == 1 && srgModel == 1) {
                return new PatchResult(data, 0, 0, 1, 1);
            }
            throw new IllegalStateException("Unexpected PlayerInfo field-name constants: texture="
                    + textureName + ", model=" + modelName + ", alreadySrgTexture=" + srgTexture
                    + ", alreadySrgModel=" + srgModel);
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return new PatchResult(writer.toByteArray(), textureName, modelName, 0, 0);
    }

    private static int count(String text, String needle) {
        int count = 0;
        int offset = 0;
        while ((offset = text.indexOf(needle, offset)) >= 0) {
            count++;
            offset += needle.length();
        }
        return count;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static final class PatchResult {
        final byte[] bytes;
        final int textureNameCount;
        final int modelNameCount;
        final int srgTextureCount;
        final int srgModelCount;

        PatchResult(byte[] bytes, int textureNameCount, int modelNameCount,
                    int srgTextureCount, int srgModelCount) {
            this.bytes = bytes;
            this.textureNameCount = textureNameCount;
            this.modelNameCount = modelNameCount;
            this.srgTextureCount = srgTextureCount;
            this.srgModelCount = srgModelCount;
        }
    }
}
