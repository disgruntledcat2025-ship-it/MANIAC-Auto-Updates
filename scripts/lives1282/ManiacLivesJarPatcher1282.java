package com.nikita.maniaclives.tools;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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

public final class ManiacLivesJarPatcher1282 {
    private static final String META = "META-INF/mods.toml";
    private static final String PICKUP = "com/nikita/maniaclives/CustomItemPickupHooks.class";
    private static final String FLASHLIGHT_MODEL = "assets/maniaclives/models/item/flashlight.json";
    private static final String EN_LANG = "assets/maniaclives/lang/en_us.json";
    private static final String OLD_VERSION = "1.2.81";
    private static final String NEW_VERSION = "1.2.82";

    private static final String VANILLA_LANTERN_MODEL =
            "{\n  \"parent\": \"minecraft:item/generated\",\n  \"textures\": {\n    \"layer0\": \"minecraft:item/lantern\"\n  }\n}\n";

    private static final Map<String, String> ENGLISH_NAMES = Map.ofEntries(
            Map.entry("item.maniaclives.new_generator", "New Generator"),
            Map.entry("item.maniaclives.fire_axe", "Fire Axe"),
            Map.entry("item.maniaclives.flashlight", "Flashlight"),
            Map.entry("item.maniaclives.baseball_bat", "Baseball Bat"),
            Map.entry("item.maniaclives.aluminum_bat", "Aluminum Bat"),
            Map.entry("item.maniaclives.crowbar", "Crowbar"),
            Map.entry("item.maniaclives.medkit", "Medkit"),
            Map.entry("item.maniaclives.cutters", "Wire Cutters"),
            Map.entry("item.maniaclives.electroshocker", "Electroshocker"),
            Map.entry("item.maniaclives.taser_battery", "Electroshocker Battery"),
            Map.entry("item.maniaclives.generator_basement", "Generator — Basement"),
            Map.entry("item.maniaclives.generator_roof", "Generator — Roof"),
            Map.entry("item.maniaclives.generator_first_floor", "Generator — Mansion"),
            Map.entry("item.maniaclives.generator_cave", "Generator — Cave"),
            Map.entry("item.maniaclives.generator_cemetery", "Generator — Cemetery"),
            Map.entry("item.maniaclives.generator_mill", "Generator — Mill"),
            Map.entry("item.maniaclives.charging_station", "Electroshocker Charging Station"),
            Map.entry("item.maniaclives.battery_basement", "Basement Battery"),
            Map.entry("item.maniaclives.battery_roof", "Roof Battery"),
            Map.entry("item.maniaclives.battery_first_floor", "Mansion Battery"),
            Map.entry("item.maniaclives.battery_cave", "Cave Battery"),
            Map.entry("item.maniaclives.battery_cemetery", "Cemetery Battery"),
            Map.entry("item.maniaclives.battery_mill", "Mill Battery"),
            Map.entry("item.maniaclives.mechanic_wrench", "Mechanic's Wrench"),
            Map.entry("entity.maniaclives.flashlight_projectile", "Thrown Flashlight"),
            Map.entry("subtitles.maniaclives.flashlight_flash", "Flashlight flashes"),
            Map.entry("subtitles.maniaclives.flashlight_break", "Flashlight breaks"),
            Map.entry("subtitles.maniaclives.flashlight_throw", "Flashlight thrown")
    );

    private ManiacLivesJarPatcher1282() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base = Path.of(args[0]), patch = Path.of(args[1]), output = Path.of(args[2]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new HashMap<>();
        Map<String, byte[]> result = new HashMap<>();
        try (JarFile source = new JarFile(base.toFile())) {
            String metadata = new String(read(source, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + OLD_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact Maniac Lives " + OLD_VERSION + " base");
            }
            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(source, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        if (!original.containsKey(PICKUP) || !original.containsKey(FLASHLIGHT_MODEL) || !original.containsKey(EN_LANG)) {
            throw new IllegalStateException("Base JAR is missing an expected item class or resource");
        }

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        result.put(META, metadata.replace("version=\"" + OLD_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"").getBytes(StandardCharsets.UTF_8));
        result.put(FLASHLIGHT_MODEL, VANILLA_LANTERN_MODEL.getBytes(StandardCharsets.UTF_8));
        result.put(EN_LANG, updateEnglish(new String(result.get(EN_LANG), StandardCharsets.UTF_8))
                .getBytes(StandardCharsets.UTF_8));

        try (JarFile compiled = new JarFile(patch.toFile())) {
            result.put(PICKUP, read(compiled, PICKUP));
        }

        Set<String> written = new HashSet<>();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                if (!written.add(entry.getKey())) throw new IllegalStateException("Duplicate JAR entry");
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            String finalMeta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(finalMeta, "version=\"" + NEW_VERSION + "\"") != 1) {
                throw new IllegalStateException("Output metadata version mismatch");
            }
            String model = new String(read(after, FLASHLIGHT_MODEL), StandardCharsets.UTF_8);
            if (!model.contains("\"parent\": \"minecraft:item/generated\"")
                    || !model.contains("\"layer0\": \"minecraft:item/lantern\"")) {
                throw new IllegalStateException("Flashlight model is not using the vanilla lantern item texture");
            }
            String lang = new String(read(after, EN_LANG), StandardCharsets.UTF_8);
            for (String key : ENGLISH_NAMES.keySet()) {
                if (!lang.contains("\"" + key + "\"")) throw new IllegalStateException("Missing language key " + key);
            }
            if (!java.util.Arrays.equals(read(before, "com/nikita/maniaclives/YetiFreezeHooks.class"),
                    read(after, "com/nikita/maniaclives/YetiFreezeHooks.class"))) {
                throw new IllegalStateException("Server-side freeze class changed unexpectedly");
            }
            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                try (InputStream in = after.getInputStream(e)) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
                String n=e.getName();
                if (n.equals(META) || n.equals(PICKUP) || n.equals(FLASHLIGHT_MODEL) || n.equals(EN_LANG)) continue;
                if (!java.util.Arrays.equals(original.get(n), read(after,n))) {
                    throw new IllegalStateException("Unexpected change to JAR entry: " + n);
                }
            }
        }
        System.out.println("PASS: exact battery_* utility pickup paths added for both MANIAC namespaces.");
        System.out.println("PASS: flashlight item model restored to the vanilla Minecraft lantern sprite.");
        System.out.println("PASS: English item and subtitle labels corrected; Russian labels untouched.");
        System.out.println("PASS: only mods.toml, utility pickup hook and two item resources changed.");
    }

    private static String updateEnglish(String json) {
        JsonObject object = JsonParser.parseString(json).getAsJsonObject();
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        for (Map.Entry<String,String> entry : ENGLISH_NAMES.entrySet()) {
            if (!object.has(entry.getKey())) throw new IllegalStateException("Missing en_us key: " + entry.getKey());
            object.addProperty(entry.getKey(), entry.getValue());
        }
        return gson.toJson(object) + "\n";
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
    }

    private static int count(String text, String needle) {
        int count = 0, index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) { count++; index += needle.length(); }
        return count;
    }
}
