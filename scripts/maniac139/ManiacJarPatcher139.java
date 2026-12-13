package com.maniacgamemod.tools;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * Adds only the isolated /test trap helper to the known-good MANIAC 1.0.136.
 * Core gameplay and settings bytecode are copied byte-for-byte from the base.
 */
public final class ManiacJarPatcher139 {
    private static final String META = "META-INF/mods.toml";
    private static final String COMMAND = "com/maniacgamemod/YetiTrapTestCommand.class";
    private static final String CORE = "com/maniacgamemod/ManiacGameMod.class";
    private static final String SETTINGS = "com/maniacgamemod/client/ManiacSettingsScreen.class";

    private ManiacJarPatcher139() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base = Path.of(args[0]), patch = Path.of(args[1]), output = Path.of(args[2]);
        output.toAbsolutePath().getParent().toFile().mkdirs();

        byte[] originalCore;
        byte[] originalSettings;
        try (JarFile source = new JarFile(base.toFile())) {
            originalCore = readEntry(source, CORE);
            originalSettings = readEntry(source, SETTINGS);
            String metadata = new String(readEntry(source, META), java.nio.charset.StandardCharsets.UTF_8);
            if (!metadata.contains("version=\"1.0.136\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.136 base JAR");
            }
        }

        try (JarFile source = new JarFile(base.toFile());
             JarFile compiled = new JarFile(patch.toFile());
             JarOutputStream destination = new JarOutputStream(Files.newOutputStream(output))) {
            Set<String> written = new HashSet<>();
            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                byte[] data;
                try (var in = source.getInputStream(old)) { data = in.readAllBytes(); }
                if (old.getName().equals(META)) {
                    String metadata = new String(data, java.nio.charset.StandardCharsets.UTF_8);
                    data = metadata.replaceFirst("version=\\\"1\\\\.0\\\\.136\\\"",
                            "version=\\\"1.0.139\\\"").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
                put(destination, old.getName(), data, old.getTime(), written);
            }

            JarEntry command = compiled.getJarEntry(COMMAND);
            if (command == null) throw new IllegalStateException("Compiled patch missing " + COMMAND);
            try (InputStream in = compiled.getInputStream(command)) {
                put(destination, COMMAND, in.readAllBytes(), -1L, written);
            }
        }

        try (JarFile result = new JarFile(output.toFile())) {
            String metadata = new String(readEntry(result, META), java.nio.charset.StandardCharsets.UTF_8);
            if (!metadata.contains("version=\"1.0.139\"")) {
                throw new IllegalStateException("Output metadata version mismatch");
            }
            if (!java.util.Arrays.equals(originalCore, readEntry(result, CORE))) {
                throw new IllegalStateException("Core gameplay bytecode changed unexpectedly");
            }
            if (!java.util.Arrays.equals(originalSettings, readEntry(result, SETTINGS))) {
                throw new IllegalStateException("MANIAC settings/skin preview bytecode changed unexpectedly");
            }
            for (String path : new String[] {
                    COMMAND,
                    "com/maniacgamemod/block/IcicleTrapBlock.class",
                    "com/maniacgamemod/block/ModBlocks.class",
                    "com/maniacgamemod/IcicleChargeHooks.class"
            }) {
                if (result.getEntry(path) == null) throw new IllegalStateException("Output missing " + path);
            }
            Enumeration<JarEntry> verify = result.entries();
            while (verify.hasMoreElements()) {
                try (var in = result.getInputStream(verify.nextElement())) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
        }
        System.out.println("PASS: MANIAC 1.0.136 core gameplay and settings bytecode preserved exactly; /test trap class added; archive integrity verified.");
    }

    private static byte[] readEntry(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry " + name);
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
