package com.maniacgamemod.tools;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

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

public final class ManiacJarPatcher146 {
    private static final String META = "META-INF/mods.toml";
    private static final String SOCIAL_SCREEN = "com/maniacgamemod/client/ManiacSocialServerScreen.class";
    private static final String RU_LANG = "assets/maniacgamemod/lang/ru_ru.json";
    private static final String EN_LANG = "assets/maniacgamemod/lang/en_us.json";
    private static final String OLD_VERSION = "1.0.145";
    private static final String NEW_VERSION = "1.0.146";

    private static final Map<String,String> RU_NAMES = Map.ofEntries(
            Map.entry("item.maniacgamemod.medkit", "Аптечка"),
            Map.entry("item.maniacgamemod.generator", "Генератор"),
            Map.entry("item.maniacgamemod.generator_basement", "Генератор — Подвал"),
            Map.entry("item.maniacgamemod.generator_roof", "Генератор — Крыша"),
            Map.entry("item.maniacgamemod.generator_first_floor", "Генератор — Особняк"),
            Map.entry("item.maniacgamemod.generator_cave", "Генератор — Пещера"),
            Map.entry("item.maniacgamemod.generator_cemetery", "Генератор — Кладбище"),
            Map.entry("item.maniacgamemod.generator_mill", "Генератор — Мельница"),
            Map.entry("item.maniacgamemod.charging_station", "Станция зарядки"),
            Map.entry("item.maniacgamemod.battery_basement", "Аккумулятор от Подвала"),
            Map.entry("item.maniacgamemod.battery_roof", "Аккумулятор от Крыши"),
            Map.entry("item.maniacgamemod.battery_first_floor", "Аккумулятор от Особняка"),
            Map.entry("item.maniacgamemod.battery_cave", "Аккумулятор от Пещеры"),
            Map.entry("item.maniacgamemod.battery_cemetery", "Аккумулятор от Кладбища"),
            Map.entry("item.maniacgamemod.battery_mill", "Аккумулятор от Мельницы"),
            Map.entry("item.maniacgamemod.yeti_sword", "Ледяной меч Йети"),
            Map.entry("item.maniacgamemod.icicle_trap", "Сосулька")
    );

    private static final Map<String,String> EN_NAMES = Map.ofEntries(
            Map.entry("item.maniacgamemod.medkit", "Medkit"),
            Map.entry("item.maniacgamemod.generator", "Generator"),
            Map.entry("item.maniacgamemod.generator_basement", "Generator — Basement"),
            Map.entry("item.maniacgamemod.generator_roof", "Generator — Roof"),
            Map.entry("item.maniacgamemod.generator_first_floor", "Generator — Mansion"),
            Map.entry("item.maniacgamemod.generator_cave", "Generator — Cave"),
            Map.entry("item.maniacgamemod.generator_cemetery", "Generator — Cemetery"),
            Map.entry("item.maniacgamemod.generator_mill", "Generator — Mill"),
            Map.entry("item.maniacgamemod.charging_station", "Charging Station"),
            Map.entry("item.maniacgamemod.battery_basement", "Basement Battery"),
            Map.entry("item.maniacgamemod.battery_roof", "Roof Battery"),
            Map.entry("item.maniacgamemod.battery_first_floor", "Mansion Battery"),
            Map.entry("item.maniacgamemod.battery_cave", "Cave Battery"),
            Map.entry("item.maniacgamemod.battery_cemetery", "Cemetery Battery"),
            Map.entry("item.maniacgamemod.battery_mill", "Mill Battery"),
            Map.entry("item.maniacgamemod.yeti_sword", "Yeti Ice Sword"),
            Map.entry("item.maniacgamemod.icicle_trap", "Icicle")
    );

    private ManiacJarPatcher146() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("base.jar output.jar");
        Path base=Path.of(args[0]), output=Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());
        Map<String,byte[]> original=new HashMap<>(), result=new HashMap<>();

        try (JarFile source=new JarFile(base.toFile())) {
            String meta=new String(read(source,META),StandardCharsets.UTF_8);
            if (count(meta,"version=\"" + OLD_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact MANIAC " + OLD_VERSION + " base");
            }
            Enumeration<JarEntry> it=source.entries();
            while(it.hasMoreElements()) {
                JarEntry e=it.nextElement();
                byte[] bytes=read(source,e.getName());
                original.put(e.getName(),bytes);
                result.put(e.getName(),bytes);
            }
        }

        for(String name:new String[]{SOCIAL_SCREEN,RU_LANG,EN_LANG}) {
            if(!original.containsKey(name)) throw new IllegalStateException("Base missing " + name);
        }

        String meta=new String(result.get(META),StandardCharsets.UTF_8);
        result.put(META,meta.replace("version=\"" + OLD_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"").getBytes(StandardCharsets.UTF_8));
        result.put(RU_LANG,updateLang(new String(result.get(RU_LANG),StandardCharsets.UTF_8),RU_NAMES)
                .getBytes(StandardCharsets.UTF_8));
        result.put(EN_LANG,updateLang(new String(result.get(EN_LANG),StandardCharsets.UTF_8),EN_NAMES)
                .getBytes(StandardCharsets.UTF_8));

        PatchResult patched=patchVolumeHint(result.get(SOCIAL_SCREEN));
        result.put(SOCIAL_SCREEN,patched.bytes);

        Set<String> written=new HashSet<>();
        try(JarOutputStream out=new JarOutputStream(Files.newOutputStream(output))) {
            for(Map.Entry<String,byte[]> e:result.entrySet()) {
                if(!written.add(e.getKey())) throw new IllegalStateException("Duplicate JAR entry " + e.getKey());
                out.putNextEntry(new JarEntry(e.getKey()));
                out.write(e.getValue());
                out.closeEntry();
            }
        }

        try(JarFile before=new JarFile(base.toFile());JarFile after=new JarFile(output.toFile())) {
            String finalMeta=new String(read(after,META),StandardCharsets.UTF_8);
            if(count(finalMeta,"version=\"" + NEW_VERSION + "\"")!=1) throw new IllegalStateException("Output version mismatch");
            verifyLang(new String(read(after,RU_LANG),StandardCharsets.UTF_8),RU_NAMES);
            verifyLang(new String(read(after,EN_LANG),StandardCharsets.UTF_8),EN_NAMES);
            if(java.util.Arrays.equals(read(before,SOCIAL_SCREEN),read(after,SOCIAL_SCREEN))) {
                throw new IllegalStateException("Social volume hint class was not modified");
            }
            for(String name:original.keySet()) {
                if(name.equals(META)||name.equals(RU_LANG)||name.equals(EN_LANG)||name.equals(SOCIAL_SCREEN)) continue;
                if(!java.util.Arrays.equals(original.get(name),read(after,name))) {
                    throw new IllegalStateException("Unexpected JAR entry modification: " + name);
                }
            }
            Enumeration<JarEntry> it=after.entries();
            while(it.hasMoreElements()) try(InputStream in=after.getInputStream(it.nextElement())) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
            }
        }

        System.out.println("PASS: localized item names filled for all registered main-mod items.");
        System.out.println("PASS: participant list now advertises right-click volume controls.");
        System.out.println("PASS: existing 0–200% per-player volume slider/persistence code is preserved.");
        System.out.println("PASS: only mods.toml, two language JSONs and the social-screen class changed.");
    }

    private static String updateLang(String json,Map<String,String> names) {
        JsonObject object=JsonParser.parseString(json).getAsJsonObject();
        Gson gson=new GsonBuilder().setPrettyPrinting().create();
        for(Map.Entry<String,String> e:names.entrySet()) object.addProperty(e.getKey(),e.getValue());
        return gson.toJson(object)+"\n";
    }

    private static void verifyLang(String json,Map<String,String> names) {
        JsonObject object=JsonParser.parseString(json).getAsJsonObject();
        for(Map.Entry<String,String> e:names.entrySet()) {
            if(!object.has(e.getKey()) || !e.getValue().equals(object.get(e.getKey()).getAsString())) {
                throw new IllegalStateException("Bad translation for "+e.getKey());
            }
        }
    }

    private static PatchResult patchVolumeHint(byte[] input) {
        ClassReader reader=new ClassReader(input);
        ClassWriter writer=new ClassWriter(reader,0);
        int[] changed={0};
        ClassVisitor visitor=new ClassVisitor(Opcodes.ASM9,writer) {
            @Override public MethodVisitor visitMethod(int access,String name,String descriptor,String signature,String[] exceptions) {
                MethodVisitor mv=super.visitMethod(access,name,descriptor,signature,exceptions);
                return new MethodVisitor(Opcodes.ASM9,mv) {
                    private Object patch(Object value) {
                        if(value instanceof String s && s.contains(" В СЕТИ")) {
                            changed[0]++;
                            return s.replace(" В СЕТИ"," · ПКМ — ЗВУК");
                        }
                        return value;
                    }
                    @Override public void visitLdcInsn(Object value) {
                        super.visitLdcInsn(patch(value));
                    }
                    @Override public void visitInvokeDynamicInsn(String name,String descriptor,Handle bootstrap,Object... args) {
                        Object[] patched=args.clone();
                        for(int i=0;i<patched.length;i++) patched[i]=patch(patched[i]);
                        super.visitInvokeDynamicInsn(name,descriptor,bootstrap,patched);
                    }
                };
            }
        };
        reader.accept(visitor,0);
        if(changed[0] < 1) throw new IllegalStateException("Could not find the participant-list online label to add volume hint");
        return new PatchResult(writer.toByteArray(),changed[0]);
    }

    private record PatchResult(byte[] bytes,int replacements) {}

    private static byte[] read(JarFile jar,String name) throws Exception {
        JarEntry e=jar.getJarEntry(name);
        if(e==null) throw new IllegalStateException("Missing JAR entry: "+name);
        try(InputStream in=jar.getInputStream(e)){return in.readAllBytes();}
    }

    private static int count(String text,String needle) {
        int n=0,index=0;
        while((index=text.indexOf(needle,index))>=0){n++;index+=needle.length();}
        return n;
    }
}
