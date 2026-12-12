package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/** ASM patcher for the MANIAC 1.0.122 base. */
public final class ManiacJarPatcher124 {
    private static final String MOD = "com/maniacgamemod/ManiacGameMod.class";
    private static final String READY = "com/maniacgamemod/ManiacGameMod$SetReadyPacket.class";
    private static final String ROUND_HOOKS = "com/maniacgamemod/RoundIntegrityHooks.class";
    private static final String ICICLE = "com/maniacgamemod/block/IcicleTrapBlock.class";
    private static final String EXTRA = "com/maniacgamemod/RoundIntegrityHooksExtra.class";
    private static final String MENU = "com/maniacgamemod/client/ManiacMenuScreen.class";
    private static final String CUSTOM = "com/maniacgamemod/client/ManiacCustomizationStudioScreen.class";
    private static final String SETTINGS = "com/maniacgamemod/client/ManiacClientSettings.class";
    private static final String PALETTE = "com/maniacgamemod/client/NewYearPalette.class";
    private static final String THEME_HOOKS = "com/maniacgamemod/client/ManiacThemeHooks.class";
    private static final String SNOW = "com/maniacgamemod/client/NewYearSnowOverlay.class";
    private static final String MODS_TOML = "META-INF/mods.toml";
    private static final String SERVER_DESC = "(Lnet/minecraft/server/MinecraftServer;)V";
    private static final String ROUND_HOOK_DESC = "(Lnet/minecraft/server/MinecraftServer;)V";

    private ManiacJarPatcher124() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException(
                "Usage: ManiacJarPatcher124 base.jar compiled-patch.jar output.jar");

        Path base = Path.of(args[0]);
        Path patch = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Map<String, byte[]> replacements = new HashMap<>();

        try (JarFile patchJar = new JarFile(patch.toFile())) {
            for (String name : new String[]{ICICLE, EXTRA, PALETTE, THEME_HOOKS, SNOW}) {
                requireClass(patchJar, name, replacements);
            }
        }

        int readyFixes = 0;
        int abilityFixes = 0;
        int spawnReapplyHooks = 0;
        int menuAlignments = 0;
        int dropdownArrayFixes = 0;
        int dropdownClickFixes = 0;
        int themeNormalizers = 0;
        int themeAccentFixes = 0;

        output.toAbsolutePath().getParent().toFile().mkdirs();
        try (JarFile baseJar = new JarFile(base.toFile());
             JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry = baseJar.getJarEntry(MODS_TOML);
            if (metaEntry == null) throw new IllegalStateException("Base JAR has no mods.toml");
            String meta;
            try (var in = baseJar.getInputStream(metaEntry)) {
                meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("version=\"1.0.122\"")) {
                throw new IllegalStateException("Expected exact MANIAC 1.0.122 base JAR.");
            }

            var entries = baseJar.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                if (replacements.containsKey(name)) continue;

                byte[] data;
                try (var in = baseJar.getInputStream(old)) {
                    data = in.readAllBytes();
                }

                switch (name) {
                    case MODS_TOML -> data = meta.replaceFirst(
                            "version=\"1\\.0\\.122\"", "version=\"1.0.124\"")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    case MOD -> {
                        TransformStats stats = transformMain(data);
                        data = stats.bytes;
                        abilityFixes += stats.abilityFixes;
                    }
                    case READY -> {
                        TransformStats stats = transformReady(data);
                        data = stats.bytes;
                        verifyReadyStack(data);
                        readyFixes += stats.readyFixes;
                    }
                    case ROUND_HOOKS -> {
                        TransformStats stats = transformRoundHooks(data);
                        data = stats.bytes;
                        spawnReapplyHooks += stats.spawnHooks;
                    }
                    case MENU -> {
                        TransformStats stats = transformMenu(data);
                        data = stats.bytes;
                        menuAlignments += stats.menuAlignments;
                    }
                    case CUSTOM -> {
                        TransformStats stats = transformCustomization(data);
                        data = stats.bytes;
                        dropdownArrayFixes += stats.dropdownArrayFixes;
                        dropdownClickFixes += stats.dropdownClickFixes;
                        themeAccentFixes += stats.themeAccentFixes;
                    }
                    case SETTINGS -> {
                        TransformStats stats = transformSettings(data);
                        data = stats.bytes;
                        themeNormalizers += stats.themeNormalizers;
                    }
                    default -> { }
                }

                JarEntry next = new JarEntry(name);
                next.setTime(old.getTime());
                out.putNextEntry(next);
                out.write(data);
                out.closeEntry();
            }

            for (Map.Entry<String, byte[]> entry : replacements.entrySet()) {
                JarEntry next = new JarEntry(entry.getKey());
                out.putNextEntry(next);
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        requireCount("idempotent ready handler", readyFixes, 1);
        requireCount("per-player ability type", abilityFixes, 1);
        requireCount("saved-spawn reapply hook", spawnReapplyHooks, 1);
        requireCount("main-menu label alignment", menuAlignments, 1);
        requireCount("six-entry theme dropdown", dropdownArrayFixes, 1);
        requireCount("theme dropdown ID remap", dropdownClickFixes, 1);
        requireCount("old theme ID migration", themeNormalizers, 1);
        requireCount("NEW YEAR accent", themeAccentFixes, 1);

        try (JarFile result = new JarFile(output.toFile())) {
            for (String required : new String[]{MOD, READY, ROUND_HOOKS, ICICLE, EXTRA,
                    MENU, CUSTOM, SETTINGS, PALETTE, THEME_HOOKS, SNOW}) {
                if (result.getJarEntry(required) == null) {
                    throw new IllegalStateException("Required JAR entry missing: " + required);
                }
            }
            String resultMeta;
            try (var in = result.getInputStream(result.getJarEntry(MODS_TOML))) {
                resultMeta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!resultMeta.contains("version=\"1.0.124\"")) {
                throw new IllegalStateException("MANIAC metadata did not update to 1.0.124.");
            }
        }

        System.out.println("PASS: MANIAC 1.0.124 patched.");
        System.out.println("Ready packet idempotence fixes: " + readyFixes);
        System.out.println("Per-player ability type fixes: " + abilityFixes);
        System.out.println("Saved spawn reapply hooks: " + spawnReapplyHooks);
        System.out.println("Menu label alignment fixes: " + menuAlignments);
        System.out.println("Dropdown array and click remaps: " + dropdownArrayFixes + "/" + dropdownClickFixes);
        System.out.println("Old theme ID migrations: " + themeNormalizers);
        System.out.println("NEW YEAR accent fixes: " + themeAccentFixes);
        System.out.println("New classes merged: " + replacements.keySet());
    }

    private static void requireCount(String name, int actual, int expected) {
        if (actual != expected) {
            throw new IllegalStateException("Expected " + expected + " " + name + ", found " + actual);
        }
    }

    private static void requireClass(JarFile jar, String name, Map<String, byte[]> target) throws IOException {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Compiled patch is missing " + name);
        try (var in = jar.getInputStream(entry)) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length < 8 || bytes[0] != (byte)0xCA || bytes[1] != (byte)0xFE
                    || bytes[2] != (byte)0xBA || bytes[3] != (byte)0xBE) {
                throw new IllegalStateException("Invalid class file " + name);
            }
            target.put(name, bytes);
        }
    }

    private record TransformStats(byte[] bytes, int readyFixes, int abilityFixes,
                                  int spawnHooks, int menuAlignments,
                                  int dropdownArrayFixes, int dropdownClickFixes,
                                  int themeNormalizers, int themeAccentFixes) {
        static TransformStats unchanged(byte[] bytes) {
            return new TransformStats(bytes, 0, 0, 0, 0, 0, 0, 0, 0);
        }
    }

    private static ClassNode readNode(byte[] original) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(original).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeNode(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static TransformStats transformMain(byte[] original) {
        ClassNode node = readNode(original);
        int ability = 0;

        for (MethodNode method : node.methods) {
            if (!method.name.equals("useManiacAbility")
                    || !method.desc.equals("(Lnet/minecraft/server/level/ServerPlayer;)V")) continue;

            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof FieldInsnNode field
                        && field.getOpcode() == Opcodes.GETSTATIC
                        && field.owner.equals("com/maniacgamemod/ManiacGameMod")
                        && field.name.equals("selectedManiacType")
                        && field.desc.equals("I")) {
                    InsnList replacement = new InsnList();
                    replacement.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    replacement.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                            "com/maniacgamemod/RoundIntegrityHooksExtra",
                            "getAssignedManiacType",
                            "(Lnet/minecraft/server/level/ServerPlayer;)I",
                            false));
                    method.instructions.insertBefore(insn, replacement);
                    method.instructions.remove(insn);
                    ability++;
                }
                insn = next;
            }
        }
        return new TransformStats(ability == 0 ? original : writeNode(node), 0, ability, 0, 0, 0, 0, 0, 0);
    }

    private static TransformStats transformReady(byte[] original) {
        ClassNode node = readNode(original);
        int fixes = 0;
        int preservedIfne = 0;

        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof MethodInsnNode call
                        && call.getOpcode() == Opcodes.INVOKEINTERFACE
                        && call.owner.equals("java/util/Set")
                        && call.name.equals("add")
                        && call.desc.equals("(Ljava/lang/Object;)Z")) {
                    AbstractInsnNode branch = nextOpcode(insn);
                    if (!(branch instanceof JumpInsnNode jump) || jump.getOpcode() != Opcodes.IFNE) {
                        throw new IllegalStateException(
                                "Ready Set.add call is not followed by its original IFNE branch.");
                    }

                    // Keep the original branch opcode and frame layout. Only
                    // replace Set.add with a static helper having the exact
                    // same operand-stack signature and boolean return type.
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = "com/maniacgamemod/RoundIntegrityHooksExtra";
                    call.name = "addReadyIdempotently";
                    call.desc = "(Ljava/util/Set;Ljava/lang/Object;)Z";
                    call.itf = false;
                    fixes++;
                    preservedIfne++;
                }
                insn = next;
            }
        }

        if (preservedIfne != 1) {
            throw new IllegalStateException("Expected one original IFNE ready branch, found " + preservedIfne);
        }
        return new TransformStats(fixes == 0 ? original : writeNode(node), fixes, 0, 0, 0, 0, 0, 0, 0);
    }

    private static void verifyReadyStack(byte[] bytes) throws AnalyzerException {
        ClassNode node = readNode(bytes);
        int verified = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("lambda$handle$1")) continue;
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
            verified++;
        }
        if (verified != 1) {
            throw new IllegalStateException("Expected exactly one ready-packet lambda to verify, found " + verified);
        }
    }

    private static TransformStats transformRoundHooks(byte[] original) {
        ClassNode node = readNode(original);
        int hooks = 0;

        for (MethodNode method : node.methods) {
            if (!method.name.equals("reconcileRoundParticipants")
                    || !method.desc.equals(ROUND_HOOK_DESC)) continue;

            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && call.getOpcode() == Opcodes.INVOKESTATIC
                        && call.owner.equals("com/maniacgamemod/RoundIntegrityHooks")
                        && call.name.equals("reconcilePlayers")
                        && call.desc.equals("(Lnet/minecraft/server/MinecraftServer;Z)V")) {
                    InsnList extra = new InsnList();
                    extra.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    extra.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                            "com/maniacgamemod/RoundIntegrityHooksExtra",
                            "reapplySavedRoundSpawns", SERVER_DESC, false));
                    method.instructions.insert(call, extra);
                    hooks++;
                }
            }
        }
        return new TransformStats(hooks == 0 ? original : writeNode(node), 0, 0, hooks, 0, 0, 0, 0, 0);
    }

    private static TransformStats transformMenu(byte[] original) {
        ClassNode node = readNode(original);
        int fixes = 0;

        for (MethodNode method : node.methods) {
            if (!method.name.equals("renderStatic")
                    || !method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIFZ)V")) continue;

            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode call)
                        || call.getOpcode() != Opcodes.INVOKEVIRTUAL
                        || !call.owner.equals("com/maniacgamemod/client/ManiacMenuScreen")
                        || !call.name.equals("drawCentered")
                        || !call.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/network/chat/Component;III)V")) {
                    continue;
                }

                AbstractInsnNode cursor = insn.getPrevious();
                int scanned = 0;
                while (cursor != null && scanned++ < 9) {
                    if (cursor instanceof IntInsnNode value && value.operand == 68) {
                        value.operand = 78;
                        fixes++;
                        break;
                    }
                    cursor = cursor.getPrevious();
                }
            }
        }
        return new TransformStats(fixes == 0 ? original : writeNode(node), 0, 0, 0, fixes, 0, 0, 0, 0);
    }

    private static TransformStats transformCustomization(byte[] original) {
        ClassNode node = readNode(original);
        int arrayFixes = 0;
        int clickFixes = 0;
        int accentFixes = 0;

        for (MethodNode method : node.methods) {
            if (method.name.equals("drawThemeDropdown")
                    && method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;II)V")) {
                // Replace the seven names with six names. NEW YEAR remains stored as theme ID 6.
                TypeInsnNode stringArray = null;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof TypeInsnNode type && type.getOpcode() == Opcodes.ANEWARRAY
                            && type.desc.equals("java/lang/String")) {
                        stringArray = type;
                        break;
                    }
                }
                if (stringArray == null) throw new IllegalStateException("Theme dropdown string array not found.");

                AbstractInsnNode start = previousOpcode(stringArray);
                AbstractInsnNode end = nextOpcode(stringArray);
                while (end != null && !(end instanceof VarInsnNode var && var.getOpcode() == Opcodes.ASTORE)) {
                    end = end.getNext();
                }
                if (start == null || end == null || !(start instanceof IntInsnNode size) || size.operand != 7) {
                    throw new IllegalStateException("Unexpected theme dropdown array initializer.");
                }
                int namesLocal = ((VarInsnNode) end).var;
                AbstractInsnNode after = end.getNext();

                InsnList replacement = new InsnList();
                replacement.add(new IntInsnNode(Opcodes.BIPUSH, 6));
                replacement.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/String"));
                String[] names = {"ТЁМНАЯ", "СВЕТЛАЯ", "МОЯ ТЕМА", "ЧЁРНАЯ БЕЗДНА", "NEXUS", "NEW YEAR"};
                for (int i = 0; i < names.length; i++) {
                    replacement.add(new InsnNode(Opcodes.DUP));
                    replacement.add(new InsnNode(Opcodes.ICONST_0 + i));
                    replacement.add(new LdcInsnNode(names[i]));
                    replacement.add(new InsnNode(Opcodes.AASTORE));
                }
                replacement.add(new VarInsnNode(Opcodes.ASTORE, namesLocal));
                method.instructions.insertBefore(start, replacement);
                AbstractInsnNode cursor = start;
                while (cursor != after) {
                    AbstractInsnNode next = cursor.getNext();
                    method.instructions.remove(cursor);
                    cursor = next;
                }
                arrayFixes++;

                // The selected theme is ID 6, but its visible list index is now 5.
                int selectedMappings = 0;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn instanceof FieldInsnNode field
                            && field.getOpcode() == Opcodes.GETFIELD
                            && field.owner.equals("com/maniacgamemod/client/ManiacCustomizationStudioScreen")
                            && field.name.equals("theme") && field.desc.equals("I")) {
                        method.instructions.insert(field, new MethodInsnNode(Opcodes.INVOKESTATIC,
                                "com/maniacgamemod/client/ManiacThemeHooks",
                                "dropdownIndexForTheme", "(I)I", false));
                        selectedMappings++;
                    }
                    insn = next;
                }
                if (selectedMappings != 1) {
                    throw new IllegalStateException("Expected one selected theme index mapping, found " + selectedMappings);
                }
            }

            if (method.name.equals("m_6375_") && method.desc.equals("(DDI)Z")) {
                // Six visible choices, not seven.
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof IntInsnNode value && value.operand == 7) {
                        AbstractInsnNode next = nextOpcode(insn);
                        if (next != null && next.getOpcode() == Opcodes.IF_ICMPGE) {
                            value.operand = 6;
                            clickFixes++;
                            break;
                        }
                    }
                }

                // Visible row index 5 maps back to stable config theme ID 6.
                int remappedStores = 0;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn instanceof FieldInsnNode field
                            && field.getOpcode() == Opcodes.PUTFIELD
                            && field.owner.equals("com/maniacgamemod/client/ManiacCustomizationStudioScreen")
                            && field.name.equals("theme") && field.desc.equals("I")) {
                        AbstractInsnNode previous = previousOpcode(field);
                        if (previous instanceof VarInsnNode var && var.getOpcode() == Opcodes.ILOAD) {
                            method.instructions.insertBefore(field, new MethodInsnNode(Opcodes.INVOKESTATIC,
                                    "com/maniacgamemod/client/ManiacThemeHooks",
                                    "dropdownThemeId", "(I)I", false));
                            remappedStores++;
                        }
                    }
                    insn = next;
                }
                if (remappedStores != 1) {
                    throw new IllegalStateException("Expected one clicked theme ID mapping, found " + remappedStores);
                }
            }

            if (method.name.equals("themeAccentColor") && method.desc.equals("()I")) {
                int patchedReturns = 0;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn.getOpcode() == Opcodes.IRETURN) {
                        InsnList accent = new InsnList();
                        accent.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                                "com/maniacgamemod/client/ManiacClientSettings", "theme", "()I", false));
                        accent.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                                "com/maniacgamemod/client/ManiacThemeHooks",
                                "accentForTheme", "(II)I", false));
                        method.instructions.insertBefore(insn, accent);
                        patchedReturns++;
                    }
                    insn = next;
                }
                if (patchedReturns > 0) accentFixes++;
            }
        }

        return new TransformStats(arrayFixes + clickFixes + accentFixes == 0
                ? original : writeNode(node), 0, 0, 0, 0, arrayFixes, clickFixes, 0, accentFixes);
    }

    private static TransformStats transformSettings(byte[] original) {
        ClassNode node = readNode(original);
        int fixes = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("theme") || !method.desc.equals("()I")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() == Opcodes.IRETURN) {
                    method.instructions.insertBefore(insn, new MethodInsnNode(Opcodes.INVOKESTATIC,
                            "com/maniacgamemod/client/ManiacThemeHooks",
                            "normalizeTheme", "(I)I", false));
                    fixes++;
                }
            }
        }
        return new TransformStats(fixes == 0 ? original : writeNode(node), 0, 0, 0, 0, 0, 0, fixes, 0);
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getNext();
        while (current != null && current.getOpcode() < 0) current = current.getNext();
        return current;
    }

    private static AbstractInsnNode previousOpcode(AbstractInsnNode node) {
        AbstractInsnNode current = node.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }
}
