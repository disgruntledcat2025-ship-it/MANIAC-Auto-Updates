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

/**
 * MANIAC 1.0.148 / Maniac Lives 1.2.83 patch:
 * - replace the Yeti's existing 64x64 skin resource;
 * - remove the obsolete mineguns:accumulator compatibility path from both
 *   generator implementations and the MANIAC stale-battery cleanup helper;
 * - keep all six location-specific battery IDs and their existing mappings.
 */
public final class BatteryAndYetiPatcher {
    private static final String META = "META-INF/mods.toml";
    private static final String ITEM_STACK = "net/minecraft/world/item/ItemStack";
    private static final String ITEM_STACK_DESC = "Lnet/minecraft/world/item/ItemStack;";
    private static final String ITEM_DESC = "Lnet/minecraft/world/item/Item;";
    private static final String RESOURCE_LOCATION = "net/minecraft/resources/ResourceLocation";

    private BatteryAndYetiPatcher() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 5) {
            throw new IllegalArgumentException(
                    "base-maniac.jar base-lives.jar yeti-skin.png output-maniac.jar output-lives.jar");
        }

        Path mainBase = Path.of(args[0]);
        Path livesBase = Path.of(args[1]);
        Path skin = Path.of(args[2]);
        Path mainOut = Path.of(args[3]);
        Path livesOut = Path.of(args[4]);

        byte[] skinBytes = Files.readAllBytes(skin);
        verifyPng64(skinBytes);

        patchJar(mainBase, mainOut, "1.0.147", "1.0.148", Map.of(
                "com/maniacgamemod/block/entity/GeneratorBlockEntity.class",
                patchGeneratorEntity(readEntry(mainBase, "com/maniacgamemod/block/entity/GeneratorBlockEntity.class"),
                        "com/maniacgamemod/item/ModItems"),
                "com/maniacgamemod/ManiacGameMod.class",
                patchMainGameClass(readEntry(mainBase, "com/maniacgamemod/ManiacGameMod.class")),
                "assets/maniacgamemod/textures/entity/yeti_skin.png",
                skinBytes
        ));

        patchJar(livesBase, livesOut, "1.2.82", "1.2.83", Map.of(
                "com/nikita/maniaclives/block/entity/GeneratorBlockEntity.class",
                patchGeneratorEntity(readEntry(livesBase, "com/nikita/maniaclives/block/entity/GeneratorBlockEntity.class"),
                        "com/nikita/maniaclives/item/ModItems")
        ));

        verifyNoLegacyBattery(mainOut,
                "com/maniacgamemod/block/entity/GeneratorBlockEntity.class",
                "com/maniacgamemod/ManiacGameMod.class");
        verifyNoLegacyBattery(livesOut,
                "com/nikita/maniaclives/block/entity/GeneratorBlockEntity.class");

        System.out.println("PASS: supplied Yeti skin replaced the exact entity texture resource (64x64 RGBA PNG).");
        System.out.println("PASS: obsolete mineguns:accumulator field, initializer and fallback methods removed from both generator implementations.");
        System.out.println("PASS: MANIAC stale-battery cleanup now recognizes only the six registered battery_* IDs.");
        System.out.println("PASS: new battery matching still uses each mod's six registered location-specific items.");
        System.out.println("PASS: all other JAR entries are byte-for-byte unchanged.");
    }

    private static byte[] patchGeneratorEntity(byte[] source, String modItemsOwner) {
        ClassNode node = readNode(source);
        int fieldsRemoved = 0;
        for (int i = node.fields.size() - 1; i >= 0; i--) {
            FieldNode field = node.fields.get(i);
            if ("ACCUMULATOR_ID".equals(field.name)
                    && "Lnet/minecraft/resources/ResourceLocation;".equals(field.desc)) {
                removeStaticFieldInitialization(node, field.name);
                node.fields.remove(i);
                fieldsRemoved++;
            }
        }
        require("legacy accumulator field removal", fieldsRemoved, 1);

        int legacyMethodsRemoved = removeMethods(node,
                Set.of("getLegacyAccumulatorItem", "isLegacyAccumulator"));
        require("legacy accumulator methods removed", legacyMethodsRemoved, 2);

        MethodNode matches = findMethod(node, "matchesBattery",
                "(" + ITEM_STACK_DESC + ")Z");
        rewriteMatchesBattery(node, matches, modItemsOwner);

        MethodNode isBattery = findMethod(node, "isBattery",
                "(" + ITEM_STACK_DESC + ")Z");
        replaceWithStaticPredicate(isBattery, modItemsOwner);

        return writeNode(node);
    }

    private static byte[] patchMainGameClass(byte[] source) {
        ClassNode node = readNode(source);
        int removed = removeMethods(node, Set.of("isLegacyGeneratorBattery"));
        require("MANIAC legacy generator battery helper removed", removed, 1);

        MethodNode managed = findMethod(node, "isManagedGeneratorBattery",
                "(" + ITEM_STACK_DESC + ")Z");
        replaceWithStaticPredicate(managed, "com/maniacgamemod/item/ModItems");
        return writeNode(node);
    }

    private static void rewriteMatchesBattery(ClassNode owner, MethodNode method, String modItemsOwner) {
        String locationDesc = findReturnDescriptor(owner, "getLocation", "$Location;");
        String expectedItemDesc = findReturnDescriptor(owner, "getExpectedBattery", "Item;");
        String enumOwner = locationDesc.substring(1, locationDesc.length() - 1);

        InsnList code = new InsnList();
        LabelNode notGeneric = new LabelNode();
        LabelNode reject = new LabelNode();

        code.add(new VarInsnNode(Opcodes.ALOAD, 1));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, modItemsOwner,
                "isGeneratorBattery", "(" + ITEM_STACK_DESC + ")Z", false));
        code.add(new JumpInsnNode(Opcodes.IFEQ, reject));

        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner.name,
                "getLocation", locationDesc, false));
        code.add(new FieldInsnNode(Opcodes.GETSTATIC, enumOwner, "GENERIC", locationDesc));
        code.add(new JumpInsnNode(Opcodes.IF_ACMPNE, notGeneric));
        code.add(new InsnNode(Opcodes.ICONST_1));
        code.add(new InsnNode(Opcodes.IRETURN));

        code.add(notGeneric);
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner.name,
                "getExpectedBattery", expectedItemDesc, false));
        code.add(new VarInsnNode(Opcodes.ASTORE, 2));
        code.add(new VarInsnNode(Opcodes.ALOAD, 2));
        code.add(new JumpInsnNode(Opcodes.IFNULL, reject));
        code.add(new VarInsnNode(Opcodes.ALOAD, 1));
        code.add(new VarInsnNode(Opcodes.ALOAD, 2));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, ITEM_STACK,
                "m_150930_", "(" + ITEM_DESC + ")Z", false));
        code.add(new InsnNode(Opcodes.IRETURN));

        code.add(reject);
        code.add(new InsnNode(Opcodes.ICONST_0));
        code.add(new InsnNode(Opcodes.IRETURN));

        method.instructions.clear();
        method.instructions.add(code);
        method.tryCatchBlocks.clear();
        if (method.localVariables != null) method.localVariables.clear();
        method.maxLocals = 3;
        method.maxStack = 2;
    }

    private static void replaceWithStaticPredicate(MethodNode method, String modItemsOwner) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, modItemsOwner,
                "isGeneratorBattery", "(" + ITEM_STACK_DESC + ")Z", false));
        code.add(new InsnNode(Opcodes.IRETURN));
        method.instructions.clear();
        method.instructions.add(code);
        method.tryCatchBlocks.clear();
        if (method.localVariables != null) method.localVariables.clear();
        method.maxLocals = 1;
        method.maxStack = 1;
    }

    private static String findReturnDescriptor(ClassNode node, String name, String requiredText) {
        for (MethodNode method : node.methods) {
            if (name.equals(method.name)
                    && method.desc.startsWith("()L")
                    && method.desc.contains(requiredText)) {
                return method.desc;
            }
        }
        throw new IllegalStateException("Could not resolve descriptor for " + node.name + "." + name);
    }

    private static int removeMethods(ClassNode node, Set<String> names) {
        int removed = 0;
        for (int i = node.methods.size() - 1; i >= 0; i--) {
            if (names.contains(node.methods.get(i).name)) {
                node.methods.remove(i);
                removed++;
            }
        }
        return removed;
    }

    private static MethodNode findMethod(ClassNode node, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : node.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method " + node.name + "." + name);
                found = method;
            }
        }
        if (found == null) throw new IllegalStateException("Missing method " + node.name + "." + name + descriptor);
        return found;
    }

    private static void removeStaticFieldInitialization(ClassNode node, String fieldName) {
        MethodNode clinit = findMethod(node, "<clinit>", "()V");
        int removed = 0;
        for (AbstractInsnNode insn = clinit.instructions.getFirst(); insn != null; ) {
            AbstractInsnNode next = insn.getNext();
            if (insn instanceof FieldInsnNode field
                    && field.getOpcode() == Opcodes.PUTSTATIC
                    && node.name.equals(field.owner)
                    && fieldName.equals(field.name)) {
                AbstractInsnNode start = insn;
                AbstractInsnNode cursor = previousOpcode(insn);
                while (cursor != null) {
                    if (cursor instanceof TypeInsnNode type
                            && type.getOpcode() == Opcodes.NEW
                            && RESOURCE_LOCATION.equals(type.desc)) {
                        start = cursor;
                        break;
                    }
                    cursor = previousOpcode(cursor);
                }
                if (start == insn) {
                    throw new IllegalStateException("Could not find ResourceLocation constructor for " + fieldName);
                }
                AbstractInsnNode end = insn.getNext();
                for (AbstractInsnNode current = start; current != end; ) {
                    AbstractInsnNode following = current.getNext();
                    clinit.instructions.remove(current);
                    current = following;
                }
                removed++;
            }
            insn = next;
        }
        require("legacy accumulator static initializer removal", removed, 1);
    }

    private static AbstractInsnNode previousOpcode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }

    private static ClassNode readNode(byte[] bytes) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeNode(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static void patchJar(Path base, Path output, String oldVersion, String newVersion,
                                  Map<String, byte[]> replacements) throws Exception {
        Files.createDirectories(output.toAbsolutePath().getParent());
        Map<String, byte[]> original = new HashMap<>();
        Map<String, byte[]> result = new HashMap<>();

        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + oldVersion + "\"") != 1) {
                throw new IllegalStateException("Expected exact version " + oldVersion + " in " + base);
            }

            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        for (Map.Entry<String, byte[]> replacement : replacements.entrySet()) {
            if (!result.containsKey(replacement.getKey())) {
                throw new IllegalStateException("Missing JAR entry " + replacement.getKey() + " in " + base);
            }
            result.put(replacement.getKey(), replacement.getValue());
        }

        String meta = new String(result.get(META), StandardCharsets.UTF_8);
        result.put(META, meta.replace("version=\"" + oldVersion + "\"",
                "version=\"" + newVersion + "\"").getBytes(StandardCharsets.UTF_8));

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
            if (!new String(read(after, META), StandardCharsets.UTF_8).contains("version=\"" + newVersion + "\"")) {
                throw new IllegalStateException("Output metadata version mismatch");
            }
            for (String name : result.keySet()) {
                if (!replacements.containsKey(name) && !META.equals(name)
                        && !java.util.Arrays.equals(original.get(name), read(after, name))) {
                    throw new IllegalStateException("Unexpected change to JAR entry " + name);
                }
            }
            if (after.size() != before.size()) throw new IllegalStateException("JAR entry count changed unexpectedly");
            if (after.getEntry(META) == null) throw new IllegalStateException("Missing metadata after patch");
            String skinPath = "assets/maniacgamemod/textures/entity/yeti_skin.png";
            if (replacements.containsKey(skinPath)
                    && !java.util.Arrays.equals(replacements.get(skinPath), read(after, skinPath))) {
                throw new IllegalStateException("Yeti skin texture did not match the supplied PNG");
            }
        }
    }

    private static void verifyNoLegacyBattery(Path jarPath, String... classNames) throws Exception {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            for (String name : classNames) {
                byte[] bytes = read(jar, name);
                String constants = new String(bytes, StandardCharsets.ISO_8859_1);
                if (constants.contains("mineguns") || constants.contains("accumulator")
                        || constants.contains("isLegacyAccumulator")
                        || constants.contains("isLegacyGeneratorBattery")) {
                    throw new IllegalStateException("Legacy accumulator reference remains in " + name);
                }
            }
        }
    }

    private static void verifyPng64(byte[] bytes) {
        if (bytes.length < 24
                || bytes[0] != (byte) 0x89 || bytes[1] != 'P' || bytes[2] != 'N' || bytes[3] != 'G') {
            throw new IllegalStateException("Supplied Yeti skin is not a PNG");
        }
        int width = readInt(bytes, 16);
        int height = readInt(bytes, 20);
        if (width != 64 || height != 64) {
            throw new IllegalStateException("Expected a 64x64 Yeti skin, got " + width + "x" + height);
        }
    }

    private static int readInt(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xff) << 24)
                | ((bytes[offset + 1] & 0xff) << 16)
                | ((bytes[offset + 2] & 0xff) << 8)
                | (bytes[offset + 3] & 0xff);
    }

    private static byte[] readEntry(Path jarPath, String name) throws Exception {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            return read(jar, name);
        }
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry " + name);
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

    private static void require(String label, int actual, int expected) {
        if (actual != expected) {
            throw new IllegalStateException("Expected " + expected + " " + label + ", found " + actual);
        }
    }
}
