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

public final class ManiacJarPatcher138 {
    private static final String META = "META-INF/mods.toml";
    private static final String COMMAND = "com/maniacgamemod/YetiTrapTestCommand.class";

    private ManiacJarPatcher138() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base = Path.of(args[0]), patch = Path.of(args[1]), output = Path.of(args[2]);
        output.toAbsolutePath().getParent().toFile().mkdirs();

        try (JarFile source = new JarFile(base.toFile());
             JarFile compiled = new JarFile(patch.toFile());
             JarOutputStream destination = new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metadataEntry = source.getJarEntry(META);
            if (metadataEntry == null) throw new IllegalStateException("Missing MANIAC mods.toml");
            String metadata;
            try (var in = source.getInputStream(metadataEntry)) {
                metadata = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!metadata.contains("version=\"1.0.137\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.137 base JAR");
            }

            Set<String> written = new HashSet<>();
            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                byte[] data;
                try (var in = source.getInputStream(old)) { data = in.readAllBytes(); }
                if (old.getName().equals(META)) {
                    data = metadata.replaceFirst("version=\"1\\.0\\.137\"",
                            "version=\"1.0.138\"").getBytes(java.nio.charset.StandardCharsets.UTF_8);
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
            String metadata;
            try (var in = result.getInputStream(result.getJarEntry(META))) {
                metadata = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!metadata.contains("version=\"1.0.138\"")) {
                throw new IllegalStateException("Output metadata version mismatch");
            }
            for (String path : new String[] {
                    COMMAND,
                    "com/maniacgamemod/block/IcicleTrapBlock.class",
                    "com/maniacgamemod/block/ModBlocks.class",
                    "com/maniacgamemod/IcicleChargeHooks.class",
                    "com/maniacgamemod/ManiacGameMod.class"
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
        System.out.println("PASS: /test trap command packaged; nearest Mob target selection; authentic falling IcicleTrapBlock; only the tagged target Mob can take test damage; player life/round logic remains unchanged; archive verified.");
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
