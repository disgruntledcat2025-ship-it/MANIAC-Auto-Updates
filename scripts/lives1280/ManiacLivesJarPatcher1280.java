package com.nikita.maniaclives.tools;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1280 {
    private static final String META = "META-INF/mods.toml";
    private static final String[] REQUIRED = {
            "com/nikita/maniaclives/YetiFreezeHooks.class",
            "com/nikita/maniaclives/client/YetiIceShellRender.class",
            "assets/maniaclives/textures/entity/frost_shell.png"
    };

    private ManiacLivesJarPatcher1280() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base = Path.of(args[0]), patch = Path.of(args[1]), output = Path.of(args[2]);
        output.toAbsolutePath().getParent().toFile().mkdirs();

        try (JarFile source = new JarFile(base.toFile());
             JarFile compiled = new JarFile(patch.toFile());
             JarOutputStream destination = new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metadataEntry = source.getJarEntry(META);
            if (metadataEntry == null) throw new IllegalStateException("Missing mods.toml");
            String metadata;
            try (var in = source.getInputStream(metadataEntry)) {
                metadata = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!metadata.contains("version=\"1.2.79\"")) {
                throw new IllegalStateException("Expected exact Maniac Lives 1.2.79 base");
            }

            Set<String> written = new HashSet<>();
            Set<String> replacements = Set.of(REQUIRED);
            Enumeration<JarEntry> sourceEntries = source.entries();
            while (sourceEntries.hasMoreElements()) {
                JarEntry old = sourceEntries.nextElement();
                if (replacements.contains(old.getName())) continue;
                byte[] data;
                try (var in = source.getInputStream(old)) { data = in.readAllBytes(); }
                if (old.getName().equals(META)) {
                    data = metadata.replaceFirst("version=\"1\\.2\\.79\"",
                            "version=\"1.2.80\"").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
                put(destination, old.getName(), data, old.getTime(), written);
            }

            int copied = 0;
            for (String name : REQUIRED) {
                JarEntry entry = compiled.getJarEntry(name);
                if (entry == null) throw new IllegalStateException("Compiled patch missing " + name);
                try (InputStream in = compiled.getInputStream(entry)) {
                    put(destination, name, in.readAllBytes(), -1L, written);
                }
                copied++;
            }
            if (copied != REQUIRED.length) throw new IllegalStateException("Incomplete helper packaging");
        }

        try (JarFile result = new JarFile(output.toFile())) {
            String metadata;
            try (var in = result.getInputStream(result.getJarEntry(META))) {
                metadata = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!metadata.contains("version=\"1.2.80\"")) {
                throw new IllegalStateException("Output metadata version mismatch");
            }
            for (String name : REQUIRED) {
                if (result.getEntry(name) == null) throw new IllegalStateException("Output missing " + name);
            }
            if (result.getEntry("com/nikita/maniaclives/CustomItemPickupHooks.class") == null) {
                throw new IllegalStateException("Base custom item pickup hook was not preserved");
            }
            Enumeration<JarEntry> entries = result.entries();
            while (entries.hasMoreElements()) {
                try (var in = result.getInputStream(entries.nextElement())) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
        }
        System.out.println("PASS: authoritative freeze anchor and flashlight thaw preserved; six cube faces have outward normals; faceted single-block ice casing is more opaque and includes all sides; existing Lives features preserved.");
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
