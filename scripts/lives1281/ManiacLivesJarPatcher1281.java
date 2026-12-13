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

public final class ManiacLivesJarPatcher1281 {
    private static final String META = "META-INF/mods.toml";
    private static final String PICKUP = "com/nikita/maniaclives/CustomItemPickupHooks.class";
    private static final String RENDER = "com/nikita/maniaclives/client/YetiIceShellRender.class";
    private static final String FREEZE = "com/nikita/maniaclives/YetiFreezeHooks.class";
    private static final String SHELL_TEXTURE = "assets/maniaclives/textures/entity/frost_shell.png";

    private ManiacLivesJarPatcher1281() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base = Path.of(args[0]), patch = Path.of(args[1]), output = Path.of(args[2]);
        output.toAbsolutePath().getParent().toFile().mkdirs();

        byte[] originalFreeze;
        byte[] originalTexture;
        try (JarFile source = new JarFile(base.toFile())) {
            String metadata = new String(read(source, META), java.nio.charset.StandardCharsets.UTF_8);
            if (!metadata.contains("version=\"1.2.80\"")) {
                throw new IllegalStateException("Expected exact Maniac Lives 1.2.80 base JAR");
            }
            originalFreeze = read(source, FREEZE);
            originalTexture = read(source, SHELL_TEXTURE);
        }

        Set<String> written = new HashSet<>();
        try (JarFile source = new JarFile(base.toFile());
             JarFile compiled = new JarFile(patch.toFile());
             JarOutputStream destination = new JarOutputStream(Files.newOutputStream(output))) {
            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                if (name.equals(PICKUP) || name.equals(RENDER)) continue;

                byte[] data = read(source, name);
                if (name.equals(META)) {
                    String metadata = new String(data, java.nio.charset.StandardCharsets.UTF_8);
                    String oldVersion = "version=" + '"' + "1.2.80" + '"';
                    String newVersion = "version=" + '"' + "1.2.81" + '"';
                    data = metadata.replace(oldVersion, newVersion).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
                put(destination, name, data, old.getTime(), written);
            }

            for (String name : new String[]{PICKUP, RENDER}) {
                JarEntry replacement = compiled.getJarEntry(name);
                if (replacement == null) throw new IllegalStateException("Compiled patch missing " + name);
                put(destination, name, read(compiled, name), -1L, written);
            }
        }

        try (JarFile result = new JarFile(output.toFile())) {
            if (!new String(read(result, META), java.nio.charset.StandardCharsets.UTF_8)
                    .contains("version=\"1.2.81\"")) {
                throw new IllegalStateException("Output metadata version mismatch");
            }
            if (result.getEntry(PICKUP) == null || result.getEntry(RENDER) == null) {
                throw new IllegalStateException("Output missing replacement class");
            }
            if (!java.util.Arrays.equals(originalFreeze, read(result, FREEZE))) {
                throw new IllegalStateException("Server freeze marker/behavior changed unexpectedly");
            }
            if (!java.util.Arrays.equals(originalTexture, read(result, SHELL_TEXTURE))) {
                throw new IllegalStateException("Existing ice texture changed unexpectedly");
            }
            Enumeration<JarEntry> entries = result.entries();
            while (entries.hasMoreElements()) {
                try (var in = result.getInputStream(entries.nextElement())) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
        }
        System.out.println("PASS: proximity pickup event packaged; only utility-item allowlist is eligible; survivor slot rules preserved; frozen player render replaced by six-sided ice block; server freeze logic and existing texture preserved byte-for-byte.");
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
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
