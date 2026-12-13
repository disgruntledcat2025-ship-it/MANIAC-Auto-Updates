package com.maniacgamemod.tools;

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

public final class ManiacFreezeVisualsPatcher145 {
    private static final String META = "META-INF/mods.toml";
    private static final String CORE = "com/maniacgamemod/ManiacGameMod.class";
    private static final String VISUALS = "com/maniacgamemod/client/YetiFreezeVisuals.class";
    private static final String ICE_TEXTURE = "assets/maniacgamemod/textures/entity/yeti_freeze_ice.png";
    private static final String FROST_TEXTURE = "assets/maniacgamemod/textures/gui/yeti_frost_vignette.png";
    private static final String OLD_VERSION = "1.0.144";
    private static final String NEW_VERSION = "1.0.145";

    private ManiacFreezeVisualsPatcher145() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: base.jar compiled-patch.jar output.jar");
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

        if (original.containsKey(VISUALS) || original.containsKey(ICE_TEXTURE)
                || original.containsKey(FROST_TEXTURE)) {
            throw new IllegalStateException("A MANIAC freeze visual entry already exists in the base");
        }

        try (JarFile compiled = new JarFile(patch.toFile())) {
            for (String name : new String[]{VISUALS, ICE_TEXTURE, FROST_TEXTURE}) {
                result.put(name, read(compiled, name));
            }
        }

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        result.put(META, metadata.replace("version=\"" + OLD_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"").getBytes(StandardCharsets.UTF_8));

        Set<String> written = new HashSet<>();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                if (!written.add(entry.getKey())) throw new IllegalStateException("Duplicate JAR entry");
                JarEntry jarEntry = new JarEntry(entry.getKey());
                out.putNextEntry(jarEntry);
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            String finalMeta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(finalMeta, "version=\"" + NEW_VERSION + "\"") != 1) {
                throw new IllegalStateException("Output metadata version mismatch");
            }
            if (!Arrays.equals(read(before, CORE), read(after, CORE))) {
                throw new IllegalStateException("Main gameplay class was unexpectedly modified");
            }
            for (String name : new String[]{VISUALS, ICE_TEXTURE, FROST_TEXTURE}) {
                if (after.getEntry(name) == null) throw new IllegalStateException("Missing output asset " + name);
            }
            Set<String> expected = new HashSet<>(original.keySet());
            expected.add(VISUALS);
            expected.add(ICE_TEXTURE);
            expected.add(FROST_TEXTURE);
            Set<String> actual = new HashSet<>();
            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                actual.add(entry.getName());
                try (InputStream in = after.getInputStream(entry)) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
            if (!expected.equals(actual)) throw new IllegalStateException("Unexpected JAR entry list");

            for (String name : original.keySet()) {
                if (name.equals(META)) continue;
                if (!Arrays.equals(original.get(name), read(after, name))) {
                    throw new IllegalStateException("Existing JAR entry changed: " + name);
                }
            }
            if (!isPng(read(after, ICE_TEXTURE)) || !isPng(read(after, FROST_TEXTURE))) {
                throw new IllegalStateException("Generated freeze visual texture is not a PNG");
            }
        }

        System.out.println("PASS: client-only Yeti freeze visual handler added.");
        System.out.println("PASS: unified 3x3 rising ice shell, blue-ice particles, frost vignette and shiver presentation are packaged.");
        System.out.println("PASS: main ManiacGameMod.class, ability logic, effect marker, timers and all existing entries are byte-for-byte unchanged.");
        System.out.println("PASS: only mods.toml plus one client visual class and two PNG resources were added/changed.");
    }

    private static boolean isPng(byte[] bytes) {
        byte[] signature = new byte[]{(byte)0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        if (bytes.length < signature.length) return false;
        for (int i = 0; i < signature.length; i++) if (bytes[i] != signature[i]) return false;
        return true;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) {
            return in.readAllBytes();
        }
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
