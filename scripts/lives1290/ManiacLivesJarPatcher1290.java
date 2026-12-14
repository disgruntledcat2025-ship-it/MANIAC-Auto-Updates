package com.nikita.maniaclives.tools;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ManiacLivesJarPatcher1290 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String BASE_VERSION = "1.2.89";
    private static final String NEW_VERSION = "1.2.90";
    private static final String BASE_SHA = "561faa835d249ae654929b0634a65945dcd09a49ccfcce540e5dd50e321b66a1";

    private static final String PACKAGE = "com/nikita/maniaclives/";
    private static final String COMPONENT = "net/minecraft/network/chat/Component";
    private static final String MUTABLE_COMPONENT = "net/minecraft/network/chat/MutableComponent";
    private static final String GUI_GRAPHICS = "net/minecraft/client/gui/GuiGraphics";
    private static final String FONT = "net/minecraft/client/gui/Font";
    private static final String TRANSLATIONS = PACKAGE + "LivesTranslations";
    private static final String CLIENT_TRANSLATIONS = PACKAGE + "LivesClientTranslations";

    private static final String MAP_DESC = "Ljava/util/Map;";
    private static final String PATTERN_ARRAY_DESC = "[Ljava/util/regex/Pattern;";
    private static final String STRING_ARRAY_DESC = "[Ljava/lang/String;";
    private static final String INT_ARRAY_DESC = "[I";
    private static final String COMPONENT_RET = "L" + MUTABLE_COMPONENT + ";";
    private static final String STRING_DESC = "Ljava/lang/String;";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static final class Entry {
        final String key;
        final String ru;
        final String en;
        Entry(String key, String ru, String en) {
            this.key = key;
            this.ru = ru;
            this.en = en;
        }
    }

    private static final class TextTemplate {
        final String key;
        final String ru;
        final String en;
        final String regex;
        final int groups;
        TextTemplate(String key, String ru, String en) {
            this.key = key;
            this.ru = ru;
            this.en = en;
            int[] count = new int[1];
            this.regex = toRegex(ru, count);
            this.groups = count[0];
        }
    }

    private static final class CallSignature {
        final String owner;
        final String name;
        final String desc;
        final int opcode;
        final boolean itf;
        final String wrapperName;
        final String wrapperDesc;

        CallSignature(String owner, String name, String desc, int opcode, boolean itf) {
            this.owner = owner;
            this.name = name;
            this.desc = desc;
            this.opcode = opcode;
            this.itf = itf;
            this.wrapperName = "wrap_" + safe(name) + "_" + Integer.toHexString((owner + name + desc).hashCode());
            Type[] args = Type.getArgumentTypes(desc);
            Type[] wrapperArgs = new Type[args.length + 1];
            wrapperArgs[0] = Type.getObjectType(owner);
            System.arraycopy(args, 0, wrapperArgs, 1, args.length);
            this.wrapperDesc = Type.getMethodDescriptor(Type.getReturnType(desc), wrapperArgs);
        }

        String id() { return owner + "#" + name + desc; }
    }

    private ManiacLivesJarPatcher1290() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException("base-lives.jar output.jar localization.tsv templates.tsv");
        }

        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Path localizationPath = Path.of(args[2]);
        Path templatesPath = Path.of(args[3]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        byte[] baseBytes = Files.readAllBytes(base);
        String actualBaseSha = hex(MessageDigestHolder.sha256(baseBytes));
        if (!BASE_SHA.equals(actualBaseSha)) {
            throw new IllegalStateException("Base JAR SHA-256 mismatch. Expected " + BASE_SHA + ", got " + actualBaseSha);
        }

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + BASE_VERSION + "\"") != 1
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Expected Maniac Lives 1.2.89 requiring MANIAC 1.0.149+.");
            }
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        if (original.containsKey(TRANSLATIONS + ".class")
                || original.containsKey(CLIENT_TRANSLATIONS + ".class")) {
            throw new IllegalStateException("Localization helper classes already exist in base JAR.");
        }

        Map<String, Entry> entries = readLocalization(localizationPath);
        List<TextTemplate> templates = readTemplates(templatesPath);
        Map<String, String> sourceToKey = buildSourceMap(entries);
        Map<String, String> uppercaseToKey = buildUppercaseMap(entries);
        for (Map.Entry<String, String> upper : uppercaseToKey.entrySet()) {
            sourceToKey.putIfAbsent(upper.getKey(), upper.getValue());
        }

        JsonObject ru = readJson(require(original, "assets/maniaclives/lang/ru_ru.json"));
        JsonObject en = readJson(require(original, "assets/maniaclives/lang/en_us.json"));
        mergeLanguage(ru, en, entries, templates);
        fixExistingEnglish(en);
        String ruJson = GSON.toJson(ru) + "\n";
        String enJson = GSON.toJson(en) + "\n";
        result.put("assets/maniaclives/lang/ru_ru.json", ruJson.getBytes(StandardCharsets.UTF_8));
        result.put("assets/maniaclives/lang/en_us.json", enJson.getBytes(StandardCharsets.UTF_8));

        String literalDesc = null;
        String translatableDesc = null;
        String translatableArgsDesc = null;
        String getStringName = "getString";
        String getStringDesc = "()Ljava/lang/String;";
        boolean getStringItf = true;
        Map<String, CallSignature> clientCalls = new LinkedHashMap<>();
        Map<String, byte[]> patchedClasses = new LinkedHashMap<>();
        int literalCalls = 0;
        int clientCallsPatched = 0;

        for (Map.Entry<String, byte[]> file : original.entrySet()) {
            if (!file.getKey().endsWith(".class")) continue;
            ClassNode node = readClass(file.getValue());

            for (MethodNode method : node.methods) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (!(insn instanceof MethodInsnNode call)) continue;
                    if (COMPONENT.equals(call.owner) && call.getOpcode() == INVOKESTATIC) {
                        Type[] argsType = Type.getArgumentTypes(call.desc);
                        Type ret = Type.getReturnType(call.desc);
                        if ("m_237113_".equals(call.name) && argsType.length == 1
                                && Type.getType(String.class).equals(argsType[0])
                                && ("L" + MUTABLE_COMPONENT + ";").equals(ret.getDescriptor())) {
                            literalDesc = call.desc;
                        }
                        if ("m_237115_".equals(call.name)
                                && ("L" + MUTABLE_COMPONENT + ";").equals(ret.getDescriptor())) {
                            if (argsType.length == 1 && Type.getType(String.class).equals(argsType[0])) {
                                translatableDesc = call.desc;
                            }
                            if (argsType.length == 2 && Type.getType(String.class).equals(argsType[0])
                                    && argsType[1].getDescriptor().equals("[Ljava/lang/Object;")) {
                                translatableArgsDesc = call.desc;
                                if (translatableDesc == null) translatableDesc = call.desc;
                            }
                        }
                    }
                    if (COMPONENT.equals(call.owner) && "getString".equals(call.name)
                            && call.desc.equals(getStringDesc)) {
                        getStringName = call.name;
                        getStringItf = call.itf;
                    }
                }
            }
        }

        if (literalDesc == null) throw new IllegalStateException("Could not discover Component.literal(String) descriptor.");
        if (translatableDesc == null) throw new IllegalStateException("Could not discover Component.translatable(String) descriptor.");
        if (translatableArgsDesc == null) {
            // Component.translatable(String, Object...) exists in the 1.20.1 API
            // even when the original mod only used the no-argument overload.
            translatableArgsDesc = "(Ljava/lang/String;[Ljava/lang/Object;)L" + MUTABLE_COMPONENT + ";";
        }

        for (Map.Entry<String, byte[]> file : original.entrySet()) {
            if (!file.getKey().endsWith(".class")) continue;
            ClassNode node = readClass(file.getValue());
            boolean changed = false;

            for (MethodNode method : node.methods) {
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn instanceof MethodInsnNode call) {
                        if (COMPONENT.equals(call.owner) && call.getOpcode() == INVOKESTATIC
                                && "m_237113_".equals(call.name) && literalDesc.equals(call.desc)) {
                            call.owner = TRANSLATIONS;
                            call.name = "component";
                            call.itf = false;
                            literalCalls++;
                            changed = true;
                        } else if ((GUI_GRAPHICS.equals(call.owner) || FONT.equals(call.owner))
                                && call.getOpcode() != INVOKESTATIC
                                && hasStringArgument(call.desc)) {
                            CallSignature signature = new CallSignature(call.owner, call.name, call.desc,
                                    call.getOpcode(), call.itf);
                            clientCalls.putIfAbsent(signature.id(), signature);
                            MethodInsnNode replacement = new MethodInsnNode(INVOKESTATIC, CLIENT_TRANSLATIONS,
                                    signature.wrapperName, signature.wrapperDesc, false);
                            method.instructions.set(call, replacement);
                            clientCallsPatched++;
                            changed = true;
                        }
                    }
                    insn = next;
                }
            }

            if (changed) {
                patchedClasses.put(file.getKey(), writeClass(file.getValue(), node));
            }
        }

        if (literalCalls < 1) throw new IllegalStateException("No Component.literal call sites were redirected.");
        if (clientCalls.isEmpty()) throw new IllegalStateException("No GUI/Font string call sites were discovered.");

        for (Map.Entry<String, byte[]> entry : patchedClasses.entrySet()) {
            result.put(entry.getKey(), entry.getValue());
        }

        result.put(TRANSLATIONS + ".class", createTranslationsClass(
                literalDesc, translatableDesc, translatableArgsDesc,
                getStringName, getStringDesc, getStringItf,
                sourceToKey, templates));
        result.put(CLIENT_TRANSLATIONS + ".class", writeNewClass(createClientTranslationsClass(clientCalls)));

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

        verifyOutput(base, output, original, result, sourceToKey, templates,
                literalCalls, clientCalls, patchedClasses.keySet());

        System.out.println("PASS: redirected " + literalCalls + " hard-coded Component.literal call sites through Component.translatable.");
        System.out.println("PASS: wrapped " + clientCallsPatched + " GuiGraphics/Font calls with String arguments across " + clientCalls.size() + " unique signatures.");
        System.out.println("PASS: added " + entries.size() + " explicit language keys and " + templates.size() + " parameterized message templates.");
        System.out.println("PASS: ru_ru.json and en_us.json contain matching key sets; en_us values have been checked for Cyrillic leftovers.");
        System.out.println("PASS: helper classes use a common/server-safe component translator and a separate client-only draw-text bridge.");
        System.out.println("PASS: original directory entries and untouched JAR payloads are preserved.");
        System.out.println("PATCHED CLASSES: " + patchedClasses.size());
        System.out.println("OUTPUT ENTRIES: " + result.size());
        System.out.println("LOCALIZED ENGLISH BYTES: " + enJson.getBytes(StandardCharsets.UTF_8).length);
        System.out.println("LOCALIZED RUSSIAN BYTES: " + ruJson.getBytes(StandardCharsets.UTF_8).length);
    }

    private static Map<String, Entry> readLocalization(Path path) throws Exception {
        Map<String, Entry> result = new LinkedHashMap<>();
        int lineNo = 0;
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            lineNo++;
            if (line.isBlank()) continue;
            String[] parts = line.split("\t", -1);
            if (parts.length != 3 || parts[0].isBlank()) {
                throw new IllegalStateException("Invalid localization.tsv line " + lineNo + ": expected key<TAB>ru<TAB>en.");
            }
            Entry entry = new Entry(parts[0], parts[1], parts[2]);
            Entry previous = result.putIfAbsent(entry.key, entry);
            if (previous != null && (!previous.ru.equals(entry.ru) || !previous.en.equals(entry.en))) {
                throw new IllegalStateException("Conflicting localization key " + entry.key + " at line " + lineNo);
            }
        }
        return result;
    }

    private static List<TextTemplate> readTemplates(Path path) throws Exception {
        List<TextTemplate> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int lineNo = 0;
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            lineNo++;
            if (line.isBlank()) continue;
            String[] parts = line.split("\t", -1);
            if (parts.length != 3 || parts[0].isBlank()) {
                throw new IllegalStateException("Invalid templates.tsv line " + lineNo);
            }
            TextTemplate template = new TextTemplate(parts[0], parts[1], parts[2]);
            if (template.groups < 1) throw new IllegalStateException("Template has no %s placeholder: " + template.key);
            if (!seen.add(template.key)) throw new IllegalStateException("Duplicate template key: " + template.key);
            result.add(template);
        }
        return result;
    }

    private static Map<String, String> buildSourceMap(Map<String, Entry> entries) {
        Map<String, String> result = new LinkedHashMap<>();
        Map<String, String> sourceEnglish = new HashMap<>();
        for (Entry entry : entries.values()) {
            if (entry.ru.isEmpty()) continue;
            String previousEnglish = sourceEnglish.putIfAbsent(entry.ru, entry.en);
            if (previousEnglish != null && !previousEnglish.equals(entry.en)) {
                throw new IllegalStateException("One Russian source string maps to conflicting English text: " + entry.ru);
            }
            result.putIfAbsent(entry.ru, entry.key);
        }
        return result;
    }

    private static Map<String, String> buildUppercaseMap(Map<String, Entry> entries) {
        Map<String, String> result = new LinkedHashMap<>();
        Map<String, String> englishBySource = new HashMap<>();
        for (Entry entry : entries.values()) {
            if (entry.ru.isEmpty()) continue;
            String upper = entry.ru.toUpperCase(Locale.ROOT);
            if (upper.equals(entry.ru)) continue;
            String enUpper = entry.en.toUpperCase(Locale.ROOT);
            String prior = englishBySource.putIfAbsent(upper, enUpper);
            if (prior != null && !prior.equals(enUpper)) {
                throw new IllegalStateException("Uppercase source maps to conflicting translations: " + upper);
            }
            result.putIfAbsent(upper, entry.key + ".uppercase");
        }
        return result;
    }

    private static void mergeLanguage(JsonObject ru, JsonObject en,
                                      Map<String, Entry> entries, List<TextTemplate> templates) {
        for (Entry entry : entries.values()) {
            if (entry.ru.isEmpty()) continue;
            ru.addProperty(entry.key, entry.ru);
            en.addProperty(entry.key, entry.en);
            String upper = entry.ru.toUpperCase(Locale.ROOT);
            if (!upper.equals(entry.ru)) {
                ru.addProperty(entry.key + ".uppercase", upper);
                en.addProperty(entry.key + ".uppercase", entry.en.toUpperCase(Locale.ROOT));
            }
        }
        for (TextTemplate template : templates) {
            ru.addProperty(template.key, escapePercent(template.ru));
            en.addProperty(template.key, escapePercent(template.en));
        }
    }

    private static void fixExistingEnglish(JsonObject en) {
        Map<String, String> fixes = new LinkedHashMap<>();
        fixes.put("key.maniaclives.skill_tree", "Open Skill Tree");
        fixes.put("key.maniaclives.killer_camera", "Killer Camera");
        fixes.put("key.maniaclives.position_inventory", "Adjust Inventory Position");
        fixes.put("block.maniaclives.generator", "Generator — Universal");
        fixes.put("block.maniaclives.generator_basement", "Generator — Basement");
        fixes.put("block.maniaclives.generator_roof", "Generator — Mansion Roof");
        fixes.put("block.maniaclives.generator_first_floor", "Generator — Mansion (Floor 1)");
        fixes.put("block.maniaclives.generator_cave", "Generator — Cave");
        fixes.put("block.maniaclives.generator_cemetery", "Generator — Cemetery");
        fixes.put("block.maniaclives.generator_mill", "Generator — Mill");
        fixes.put("block.maniaclives.generator_extension", "Generator Component");
        fixes.put("block.maniaclives.charging_station", "Electroshocker Charging Station");
        fixes.put("container.maniaclives.generator", "Generator");
        fixes.put("container.maniaclives.charging_station", "Charging Station");
        fixes.put("subtitles.maniaclives.generator_insert", "Battery inserted");
        fixes.put("subtitles.maniaclives.generator_charge_start", "Battery charging started");
        fixes.put("subtitles.maniaclives.generator_charge_complete", "Battery fully charged");
        fixes.put("subtitles.maniaclives.generator_charge_progress", "Battery charging");
        fixes.put("subtitles.maniaclives.generator_overload", "Generator overloaded");
        fixes.put("subtitles.maniaclives.generator_repair_start", "Generator repair started");
        fixes.put("subtitles.maniaclives.generator_repair_progress", "Generator repair in progress");
        fixes.put("subtitles.maniaclives.generator_repair_complete", "Generator repaired");
        fixes.put("subtitles.maniaclives.generator_engine_start", "Generator started");
        fixes.put("subtitles.maniaclives.taser_shot", "Electroshocker fired");
        fixes.put("subtitles.maniaclives.taser_hit", "Electric discharge");
        fixes.put("subtitles.maniac.generator_wrench_repair", "Mechanic's wrench repairs the generator");
        fixes.put("block.maniaclives.taser_charging_station", "Electroshocker Charging Station");
        fixes.put("entity.maniaclives.new_generator", "Generator");
        fixes.put("entity.maniaclives.taser_projectile", "Electroshocker projectile");
        fixes.put("subtitles.maniaclives.medkit_heal", "Healing with a medkit");
        for (Map.Entry<String, String> fix : fixes.entrySet()) {
            en.addProperty(fix.getKey(), fix.getValue());
        }
    }

    private static JsonObject readJson(byte[] bytes) {
        JsonElement element = com.google.gson.JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        if (!element.isJsonObject()) throw new IllegalStateException("Language JSON root is not an object.");
        return element.getAsJsonObject();
    }

    private static byte[] createTranslationsClass(String literalDesc,
                                                  String translatableDesc,
                                                  String translatableArgsDesc,
                                                  String getStringName,
                                                  String getStringDesc,
                                                  boolean getStringItf,
                                                  Map<String, String> sourceToKey,
                                                  List<TextTemplate> templates) {
        ClassNode node = new ClassNode(ASM9);
        node.version = V17;
        node.access = ACC_PUBLIC | ACC_FINAL | ACC_SUPER;
        node.name = TRANSLATIONS;
        node.superName = "java/lang/Object";

        node.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC | ACC_FINAL,
                "MAPPINGS", MAP_DESC, null, null));
        node.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC | ACC_FINAL,
                "PATTERNS", PATTERN_ARRAY_DESC, null, null));
        node.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC | ACC_FINAL,
                "PATTERN_KEYS", STRING_ARRAY_DESC, null, null));
        node.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC | ACC_FINAL,
                "PATTERN_COUNTS", INT_ARRAY_DESC, null, null));

        MethodNode ctor = new MethodNode(ASM9, ACC_PRIVATE, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        node.methods.add(ctor);

        node.methods.add(createTranslationsClinit(sourceToKey, templates));
        node.methods.add(createComponentMethod(literalDesc, translatableDesc, translatableArgsDesc, templates.size()));
        node.methods.add(createTranslateTemplate(translatableArgsDesc, templates));
        node.methods.add(createTextMethod(getStringName, getStringDesc, getStringItf));

        return writeNewClass(node);
    }

    private static MethodNode createTranslationsClinit(Map<String, String> sourceToKey,
                                                       List<TextTemplate> templates) {
        MethodNode m = new MethodNode(ASM9, ACC_STATIC, "<clinit>", "()V", null, null);

        m.instructions.add(new TypeInsnNode(NEW, "java/util/HashMap"));
        m.instructions.add(new InsnNode(DUP));
        m.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/util/HashMap", "<init>", "()V", false));
        m.instructions.add(new FieldInsnNode(PUTSTATIC, TRANSLATIONS, "MAPPINGS", MAP_DESC));

        for (Map.Entry<String, String> entry : sourceToKey.entrySet()) {
            m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "MAPPINGS", MAP_DESC));
            m.instructions.add(new LdcInsnNode(entry.getKey()));
            m.instructions.add(new LdcInsnNode(entry.getValue()));
            m.instructions.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Map", "put",
                    "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", true));
            m.instructions.add(new InsnNode(POP));
        }

        m.instructions.add(new IntInsnNode(SIPUSH, templates.size()));
        m.instructions.add(new TypeInsnNode(ANEWARRAY, "java/util/regex/Pattern"));
        m.instructions.add(new FieldInsnNode(PUTSTATIC, TRANSLATIONS, "PATTERNS", PATTERN_ARRAY_DESC));

        m.instructions.add(new IntInsnNode(SIPUSH, templates.size()));
        m.instructions.add(new TypeInsnNode(ANEWARRAY, "java/lang/String"));
        m.instructions.add(new FieldInsnNode(PUTSTATIC, TRANSLATIONS, "PATTERN_KEYS", STRING_ARRAY_DESC));

        m.instructions.add(new IntInsnNode(SIPUSH, templates.size()));
        m.instructions.add(new IntInsnNode(NEWARRAY, T_INT));
        m.instructions.add(new FieldInsnNode(PUTSTATIC, TRANSLATIONS, "PATTERN_COUNTS", INT_ARRAY_DESC));

        for (int i = 0; i < templates.size(); i++) {
            TextTemplate template = templates.get(i);

            m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "PATTERNS", PATTERN_ARRAY_DESC));
            pushInt(m.instructions, i);
            m.instructions.add(new LdcInsnNode(template.regex));
            m.instructions.add(new MethodInsnNode(INVOKESTATIC, "java/util/regex/Pattern", "compile",
                    "(Ljava/lang/String;)Ljava/util/regex/Pattern;", false));
            m.instructions.add(new InsnNode(AASTORE));

            m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "PATTERN_KEYS", STRING_ARRAY_DESC));
            pushInt(m.instructions, i);
            m.instructions.add(new LdcInsnNode(template.key));
            m.instructions.add(new InsnNode(AASTORE));

            m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "PATTERN_COUNTS", INT_ARRAY_DESC));
            pushInt(m.instructions, i);
            pushInt(m.instructions, template.groups);
            m.instructions.add(new InsnNode(IASTORE));
        }

        m.instructions.add(new InsnNode(RETURN));
        return m;
    }

    private static MethodNode createComponentMethod(String literalDesc,
                                                    String translatableDesc,
                                                    String translatableArgsDesc,
                                                    int templateCount) {
        MethodNode m = new MethodNode(ASM9, ACC_PUBLIC | ACC_STATIC, "component",
                literalDesc, null, null);
        LabelNode scan = new LabelNode();
        LabelNode loop = new LabelNode();
        LabelNode next = new LabelNode();
        LabelNode fallback = new LabelNode();

        m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "MAPPINGS", MAP_DESC));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Map", "get",
                "(Ljava/lang/Object;)Ljava/lang/Object;", true));
        m.instructions.add(new TypeInsnNode(CHECKCAST, "java/lang/String"));
        m.instructions.add(new VarInsnNode(ASTORE, 1));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new JumpInsnNode(IFNULL, scan));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        if (Type.getArgumentTypes(translatableDesc).length == 2) {
            m.instructions.add(new InsnNode(ICONST_0));
            m.instructions.add(new TypeInsnNode(ANEWARRAY, "java/lang/Object"));
        }
        m.instructions.add(new MethodInsnNode(INVOKESTATIC, COMPONENT, "m_237115_", translatableDesc, true));
        m.instructions.add(new InsnNode(ARETURN));

        m.instructions.add(scan);
        m.instructions.add(new InsnNode(ICONST_0));
        m.instructions.add(new VarInsnNode(ISTORE, 2));
        m.instructions.add(loop);
        m.instructions.add(new VarInsnNode(ILOAD, 2));
        m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "PATTERNS", PATTERN_ARRAY_DESC));
        m.instructions.add(new InsnNode(ARRAYLENGTH));
        m.instructions.add(new JumpInsnNode(IF_ICMPGE, fallback));

        m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "PATTERNS", PATTERN_ARRAY_DESC));
        m.instructions.add(new VarInsnNode(ILOAD, 2));
        m.instructions.add(new InsnNode(AALOAD));
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "java/util/regex/Pattern", "matcher",
                "(Ljava/lang/CharSequence;)Ljava/util/regex/Matcher;", false));
        m.instructions.add(new VarInsnNode(ASTORE, 3));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "java/util/regex/Matcher", "matches", "()Z", false));
        m.instructions.add(new JumpInsnNode(IFEQ, next));

        m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "PATTERN_KEYS", STRING_ARRAY_DESC));
        m.instructions.add(new VarInsnNode(ILOAD, 2));
        m.instructions.add(new InsnNode(AALOAD));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new FieldInsnNode(GETSTATIC, TRANSLATIONS, "PATTERN_COUNTS", INT_ARRAY_DESC));
        m.instructions.add(new VarInsnNode(ILOAD, 2));
        m.instructions.add(new InsnNode(IALOAD));
        m.instructions.add(new MethodInsnNode(INVOKESTATIC, TRANSLATIONS, "translateTemplate",
                "(Ljava/lang/String;Ljava/util/regex/Matcher;I)" + COMPONENT_RET, false));
        m.instructions.add(new InsnNode(ARETURN));

        m.instructions.add(next);
        m.instructions.add(new IincInsnNode(2, 1));
        m.instructions.add(new JumpInsnNode(GOTO, loop));

        m.instructions.add(fallback);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKESTATIC, COMPONENT, "m_237113_", literalDesc, true));
        m.instructions.add(new InsnNode(ARETURN));
        return m;
    }

    private static MethodNode createTranslateTemplate(String translatableArgsDesc,
                                                       List<TextTemplate> templates) {
        MethodNode m = new MethodNode(ASM9, ACC_PRIVATE | ACC_STATIC, "translateTemplate",
                "(Ljava/lang/String;Ljava/util/regex/Matcher;I)" + COMPONENT_RET, null, null);
        LabelNode loop = new LabelNode();
        LabelNode done = new LabelNode();

        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new VarInsnNode(ILOAD, 2));
        m.instructions.add(new TypeInsnNode(ANEWARRAY, "java/lang/Object"));
        m.instructions.add(new VarInsnNode(ASTORE, 3));
        m.instructions.add(new InsnNode(ICONST_0));
        m.instructions.add(new VarInsnNode(ISTORE, 4));

        m.instructions.add(loop);
        m.instructions.add(new VarInsnNode(ILOAD, 4));
        m.instructions.add(new VarInsnNode(ILOAD, 2));
        m.instructions.add(new JumpInsnNode(IF_ICMPGE, done));

        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new VarInsnNode(ILOAD, 4));
        m.instructions.add(new VarInsnNode(ALOAD, 1));
        m.instructions.add(new VarInsnNode(ILOAD, 4));
        m.instructions.add(new InsnNode(ICONST_1));
        m.instructions.add(new InsnNode(IADD));
        m.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "java/util/regex/Matcher", "group",
                "(I)Ljava/lang/String;", false));
        m.instructions.add(new MethodInsnNode(INVOKESTATIC, TRANSLATIONS, "text",
                "(Ljava/lang/String;)Ljava/lang/String;", false));
        m.instructions.add(new InsnNode(AASTORE));

        m.instructions.add(new IincInsnNode(4, 1));
        m.instructions.add(new JumpInsnNode(GOTO, loop));

        m.instructions.add(done);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new VarInsnNode(ALOAD, 3));
        m.instructions.add(new MethodInsnNode(INVOKESTATIC, COMPONENT, "m_237115_", translatableArgsDesc, true));
        m.instructions.add(new InsnNode(ARETURN));
        return m;
    }

    private static MethodNode createTextMethod(String getStringName,
                                               String getStringDesc,
                                               boolean getStringItf) {
        MethodNode m = new MethodNode(ASM9, ACC_PUBLIC | ACC_STATIC, "text",
                "(Ljava/lang/String;)Ljava/lang/String;", null, null);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        m.instructions.add(new MethodInsnNode(INVOKESTATIC, TRANSLATIONS, "component",
                "(Ljava/lang/String;)" + COMPONENT_RET, false));
        m.instructions.add(new MethodInsnNode(getStringItf ? INVOKEINTERFACE : INVOKEVIRTUAL,
                COMPONENT, getStringName, getStringDesc, getStringItf));
        m.instructions.add(new InsnNode(ARETURN));
        return m;
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode(ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeClass(byte[] original, ClassNode node) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new SafeClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] writeNewClass(ClassNode node) {
        ClassWriter writer = new SafeClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static final class SafeClassWriter extends ClassWriter {
        SafeClassWriter(int flags) { super(flags); }
        SafeClassWriter(ClassReader reader, int flags) { super(reader, flags); }
        @Override protected String getCommonSuperClass(String type1, String type2) {
            if (type1.equals(type2)) return type1;
            try { return super.getCommonSuperClass(type1, type2); }
            catch (Throwable ignored) { return "java/lang/Object"; }
        }
    }

    private static ClassNode createClientTranslationsClass(Map<String, CallSignature> calls) {
        ClassNode node = new ClassNode(ASM9);
        node.version = V17;
        node.access = ACC_PUBLIC | ACC_FINAL | ACC_SUPER;
        node.name = CLIENT_TRANSLATIONS;
        node.superName = "java/lang/Object";

        MethodNode ctor = new MethodNode(ASM9, ACC_PRIVATE, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        node.methods.add(ctor);

        MethodNode text = new MethodNode(ASM9, ACC_PUBLIC | ACC_STATIC, "text",
                "(Ljava/lang/String;)Ljava/lang/String;", null, null);
        text.instructions.add(new VarInsnNode(ALOAD, 0));
        text.instructions.add(new MethodInsnNode(INVOKESTATIC, TRANSLATIONS, "text",
                "(Ljava/lang/String;)Ljava/lang/String;", false));
        text.instructions.add(new InsnNode(ARETURN));
        node.methods.add(text);

        for (CallSignature call : calls.values()) {
            node.methods.add(createClientWrapper(call));
        }
        return node;
    }

    private static MethodNode createClientWrapper(CallSignature call) {
        MethodNode m = new MethodNode(ASM9, ACC_PUBLIC | ACC_STATIC | ACC_SYNTHETIC,
                call.wrapperName, call.wrapperDesc, null, null);
        m.instructions.add(new VarInsnNode(ALOAD, 0));
        int local = 1;
        for (Type arg : Type.getArgumentTypes(call.desc)) {
            m.instructions.add(new VarInsnNode(arg.getOpcode(ILOAD), local));
            if (Type.getType(String.class).equals(arg)) {
                m.instructions.add(new MethodInsnNode(INVOKESTATIC, CLIENT_TRANSLATIONS, "text",
                        "(Ljava/lang/String;)Ljava/lang/String;", false));
            }
            local += arg.getSize();
        }
        m.instructions.add(new MethodInsnNode(call.opcode, call.owner, call.name, call.desc, call.itf));
        m.instructions.add(new InsnNode(Type.getReturnType(call.desc).getOpcode(IRETURN)));
        return m;
    }

    private static boolean hasStringArgument(String desc) {
        for (Type arg : Type.getArgumentTypes(desc)) {
            if (Type.getType(String.class).equals(arg)) return true;
        }
        return false;
    }

    private static String escapePercent(String value) {
        String marker = "__LIVES_PERCENT_S__";
        return value.replace("%s", marker).replace("%", "%%").replace(marker, "%s");
    }

    private static String toRegex(String template, int[] groups) {
        StringBuilder regex = new StringBuilder("^");
        int cursor = 0;
        while (true) {
            int next = template.indexOf("%s", cursor);
            if (next < 0) break;
            regex.append(Pattern.quote(template.substring(cursor, next).replace("%%", "%")));
            regex.append("(.*?)");
            groups[0]++;
            cursor = next + 2;
        }
        regex.append(Pattern.quote(template.substring(cursor).replace("%%", "%")));
        regex.append("$");
        return regex.toString();
    }

    private static String safe(String value) {
        return value.replaceAll("[^A-Za-z0-9_]", "_");
    }

    private static void pushInt(InsnList instructions, int value) {
        if (value >= -1 && value <= 5) {
            instructions.add(new InsnNode(value == -1 ? ICONST_M1 : ICONST_0 + value));
        } else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            instructions.add(new IntInsnNode(BIPUSH, value));
        } else {
            instructions.add(new IntInsnNode(SIPUSH, value));
        }
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original,
                                     Map<String, byte[]> expected,
                                     Map<String, String> sourceToKey,
                                     List<TextTemplate> templates,
                                     int literalCalls,
                                     Map<String, CallSignature> clientCalls,
                                     Set<String> patchedClasses) throws Exception {
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            if (after.size() != before.size() + 2) {
                throw new IllegalStateException("Unexpected JAR entry count change: " + before.size() + " -> " + after.size());
            }

            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Output metadata/dependency mismatch.");
            }

            for (String helper : new String[]{TRANSLATIONS + ".class", CLIENT_TRANSLATIONS + ".class"}) {
                if (!Arrays.equals(expected.get(helper), read(after, helper))) {
                    throw new IllegalStateException("Missing or changed helper class " + helper);
                }
            }

            JsonObject ru = readJson(read(after, "assets/maniaclives/lang/ru_ru.json"));
            JsonObject en = readJson(read(after, "assets/maniaclives/lang/en_us.json"));
            if (!ru.keySet().equals(en.keySet())) throw new IllegalStateException("ru_ru and en_us key sets differ.");
            if (ru.size() < 250) throw new IllegalStateException("Localization key count unexpectedly low: " + ru.size());
            for (Map.Entry<String, JsonElement> item : en.entrySet()) {
                String value = item.getValue().getAsString();
                if (containsCyrillic(value)) {
                    throw new IllegalStateException("English localization still contains Cyrillic text: "
                            + item.getKey() + " = " + value);
                }
            }
            for (String key : sourceToKey.values()) {
                if (!en.has(key)) throw new IllegalStateException("English language missing mapped key: " + key);
            }
            for (TextTemplate template : templates) {
                if (!en.has(template.key)) throw new IllegalStateException("English language missing template key: " + template.key);
            }

            int remainingLiteralCalls = 0;
            int remainingStringDrawCalls = 0;
            for (String classPath : patchedClasses) {
                ClassNode node = readClass(read(after, classPath));
                for (MethodNode method : node.methods) {
                    for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (!(insn instanceof MethodInsnNode call)) continue;
                        if (COMPONENT.equals(call.owner) && call.getOpcode() == INVOKESTATIC
                                && "m_237113_".equals(call.name)) remainingLiteralCalls++;
                        if ((GUI_GRAPHICS.equals(call.owner) || FONT.equals(call.owner))
                                && hasStringArgument(call.desc)) remainingStringDrawCalls++;
                    }
                }
            }
            if (remainingLiteralCalls != 0) {
                throw new IllegalStateException("Some original Component.literal calls remain unlocalized: " + remainingLiteralCalls);
            }
            if (remainingStringDrawCalls != 0) {
                throw new IllegalStateException("Some original GuiGraphics/Font String calls remain unwrapped: " + remainingStringDrawCalls);
            }
            if (literalCalls < 70 || clientCalls.size() < 2) {
                throw new IllegalStateException("Unexpectedly low text localization coverage.");
            }

            for (String name : original.keySet()) {
                if (!patchedClasses.contains(name)
                        && !META.equals(name)
                        && !"assets/maniaclives/lang/ru_ru.json".equals(name)
                        && !"assets/maniaclives/lang/en_us.json".equals(name)) {
                    if (!Arrays.equals(original.get(name), read(after, name))) {
                        throw new IllegalStateException("Unexpected untouched JAR entry changed: " + name);
                    }
                }
            }

            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static boolean containsCyrillic(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= '\u0400' && c <= '\u04FF') || c == '\u0451' || c == '\u0401') return true;
        }
        return false;
    }

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        if (bytes == null) throw new IllegalStateException("Base JAR missing " + name);
        return bytes;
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

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) s.append(String.format("%02x", b & 0xff));
        return s.toString();
    }

    private static final class MessageDigestHolder {
        static byte[] sha256(byte[] input) throws Exception {
            return java.security.MessageDigest.getInstance("SHA-256").digest(input);
        }
    }
}
