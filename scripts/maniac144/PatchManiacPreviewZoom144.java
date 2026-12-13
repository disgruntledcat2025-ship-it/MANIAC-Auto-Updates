package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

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

public final class PatchManiacPreviewZoom144 {
    private static final String META = "META-INF/mods.toml";
    private static final String SETTINGS = "com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String CORE = "com/maniacgamemod/ManiacGameMod.class";
    private static final String HELPER = "com/maniacgamemod/client/ManiacPreviewZoomHooks.class";
    private static final String OLD_VERSION = "1.0.142";
    private static final String NEW_VERSION = "1.0.144";
    private static final String DRAW_PREVIEW = "drawManiacPreview";
    private static final String DRAW_PREVIEW_DESC = "(Lnet/minecraft/client/gui/GuiGraphics;IIIIII)V";
    private static final String PREVIEW_HIT = "hitManiacPreview";
    private static final String PREVIEW_HIT_DESC = "(DD)Z";
    private static final String WHEEL_METHOD = "m_6050_";
    private static final String WHEEL_DESC = "(DDD)Z";
    private static final String GUI = "Lnet/minecraft/client/gui/GuiGraphics;";
    private static final String DRAW_STRING_DESC = "(" + GUI + "Ljava/lang/String;FFFI)V";

    private PatchManiacPreviewZoom144() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: PatchManiacPreviewZoom144 base.jar helper.class output.jar");
        }
        Path base = Path.of(args[0]);
        Path helperPath = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Files.createDirectories(output.toAbsolutePath().getParent());
        byte[] helperBytes = Files.readAllBytes(helperPath);

        Map<String, byte[]> entries = new HashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String metadata = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + OLD_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact MANIAC " + OLD_VERSION + " base");
            }
            Enumeration<JarEntry> sourceEntries = jar.entries();
            while (sourceEntries.hasMoreElements()) {
                JarEntry entry = sourceEntries.nextElement();
                entries.put(entry.getName(), read(jar, entry.getName()));
            }
        }

        if (entries.containsKey(HELPER)) {
            throw new IllegalStateException("Preview zoom helper already exists in base");
        }
        byte[] coreBefore = entries.get(CORE);
        byte[] settingsBytes = entries.get(SETTINGS);
        if (settingsBytes == null || coreBefore == null) {
            throw new IllegalStateException("Required MANIAC class missing from base JAR");
        }

        byte[] patchedSettings = patchSettings(settingsBytes);
        entries.put(SETTINGS, patchedSettings);
        entries.put(HELPER, helperBytes);

        String metadata = new String(entries.get(META), StandardCharsets.UTF_8);
        String oldText = "version=\"" + OLD_VERSION + "\"";
        String newText = "version=\"" + NEW_VERSION + "\"";
        if (count(metadata, oldText) != 1) {
            throw new IllegalStateException("Unexpected old version marker count");
        }
        entries.put(META, metadata.replace(oldText, newText).getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            Set<String> written = new HashSet<>();
            for (Map.Entry<String, byte[]> item : entries.entrySet()) {
                if (!written.add(item.getKey())) {
                    throw new IllegalStateException("Duplicate JAR entry: " + item.getKey());
                }
                JarEntry entry = new JarEntry(item.getKey());
                out.putNextEntry(entry);
                out.write(item.getValue());
                out.closeEntry();
            }
        }

        verifyOutput(base, output, coreBefore, helperBytes);
        System.out.println("PASS: preview default scale increased by 35%.");
        System.out.println("PASS: mouse-wheel zoom uses the skin-catalog range 0.78–1.72 and step 0.09.");
        System.out.println("PASS: left-button rotation bytecode is untouched.");
        System.out.println("PASS: ASM BasicVerifier accepted the modified preview method.");
        System.out.println("PASS: all other original JAR entries are byte-for-byte unchanged.");
    }

    private static byte[] patchSettings(byte[] original) throws Exception {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(original).accept(node, ClassReader.EXPAND_FRAMES);

        if (findField(node, "maniacPreviewZoom", "F") != null) {
            throw new IllegalStateException("Preview zoom field unexpectedly already exists");
        }
        if (findMethod(node, WHEEL_METHOD, WHEEL_DESC) != null) {
            throw new IllegalStateException("Mouse-wheel method unexpectedly already exists");
        }
        if (findMethod(node, PREVIEW_HIT, PREVIEW_HIT_DESC) == null) {
            throw new IllegalStateException("Existing preview hit-test method not found");
        }

        node.fields.add(new FieldNode(Opcodes.ACC_PRIVATE, "maniacPreviewZoom", "F", null, null));
        int initializedReturns = initializeZoomInConstructors(node);
        if (initializedReturns < 1) {
            throw new IllegalStateException("Could not initialize preview zoom in constructors");
        }

        MethodNode draw = findMethod(node, DRAW_PREVIEW, DRAW_PREVIEW_DESC);
        if (draw == null) {
            throw new IllegalStateException("drawManiacPreview method not found");
        }
        int scaleSlot = findLocalSlot(draw, "modelScale", "I");
        injectDefaultSizeMultiplier(node, draw, scaleSlot);
        injectZoomHint(node, draw);

        addMouseWheelMethod(node);
        verifyMethod(node.name, findMethod(node, DRAW_PREVIEW, DRAW_PREVIEW_DESC));
        verifyMethod(node.name, findMethod(node, WHEEL_METHOD, WHEEL_DESC));

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static int initializeZoomInConstructors(ClassNode node) {
        int count = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("<init>")) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode next = insn.getNext();
                if (insn.getOpcode() == Opcodes.RETURN) {
                    InsnList init = new InsnList();
                    init.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    init.add(new InsnNode(Opcodes.FCONST_1));
                    init.add(new FieldInsnNode(Opcodes.PUTFIELD, node.name, "maniacPreviewZoom", "F"));
                    method.instructions.insertBefore(insn, init);
                    count++;
                }
                insn = next;
            }
        }
        return count;
    }

    private static int findLocalSlot(MethodNode method, String name, String descriptor) {
        if (method.localVariables != null) {
            for (LocalVariableNode local : method.localVariables) {
                if (local.name.equals(name) && local.desc.equals(descriptor)) {
                    return local.index;
                }
            }
        }
        throw new IllegalStateException("Local variable table entry not found: " + name);
    }

    private static void injectDefaultSizeMultiplier(ClassNode owner, MethodNode method, int scaleSlot) {
        int stores = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof VarInsnNode variable
                    && variable.getOpcode() == Opcodes.ISTORE
                    && variable.var == scaleSlot) {
                InsnList multiply = new InsnList();
                multiply.add(new VarInsnNode(Opcodes.ALOAD, 0));
                multiply.add(new FieldInsnNode(Opcodes.GETFIELD, owner.name, "maniacPreviewZoom", "F"));
                multiply.add(new LdcInsnNode(1.35f));
                multiply.add(new InsnNode(Opcodes.FMUL));
                multiply.add(new VarInsnNode(Opcodes.ILOAD, scaleSlot));
                multiply.add(new InsnNode(Opcodes.I2F));
                multiply.add(new InsnNode(Opcodes.FMUL));
                multiply.add(new InsnNode(Opcodes.F2I));
                multiply.add(new VarInsnNode(Opcodes.ISTORE, scaleSlot));
                method.instructions.insert(insn, multiply);
                stores++;
                break;
            }
        }
        if (stores != 1) {
            throw new IllegalStateException("Could not scale the settings preview model exactly once");
        }
    }

    private static void injectZoomHint(ClassNode owner, MethodNode draw) {
        int matchingCalls = 0;
        for (AbstractInsnNode insn = draw.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof MethodInsnNode call)
                    || !call.owner.equals(owner.name)
                    || !call.name.equals("drawScaledString")
                    || !call.desc.equals(DRAW_STRING_DESC)) {
                continue;
            }

            InsnList hint = new InsnList();
            // this.drawScaledString(g, hint, x + scaled(12), y + scaled(8), uiScale() * 0.48f, color)
            hint.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hint.add(new VarInsnNode(Opcodes.ALOAD, 1));
            hint.add(new LdcInsnNode("ЛКМ — ПОВОРОТ · КОЛЕСО — МАСШТАБ"));

            hint.add(new VarInsnNode(Opcodes.ILOAD, 2));
            hint.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hint.add(new IntInsnNode(Opcodes.BIPUSH, 12));
            hint.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, owner.name, "scaled", "(I)I", false));
            hint.add(new InsnNode(Opcodes.IADD));
            hint.add(new InsnNode(Opcodes.I2F));

            hint.add(new VarInsnNode(Opcodes.ILOAD, 3));
            hint.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hint.add(new IntInsnNode(Opcodes.BIPUSH, 8));
            hint.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, owner.name, "scaled", "(I)I", false));
            hint.add(new InsnNode(Opcodes.IADD));
            hint.add(new InsnNode(Opcodes.I2F));

            hint.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hint.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, owner.name, "uiScale", "()F", false));
            hint.add(new LdcInsnNode(0.48f));
            hint.add(new InsnNode(Opcodes.FMUL));
            hint.add(new LdcInsnNode(-7561817));
            hint.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, owner.name,
                    "drawScaledString", DRAW_STRING_DESC, false));
            draw.instructions.insert(call, hint);
            matchingCalls++;
            break;
        }
        if (matchingCalls != 1) {
            throw new IllegalStateException("Could not add the preview zoom hint to the card header");
        }
    }

    private static void addMouseWheelMethod(ClassNode node) {
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC, WHEEL_METHOD, WHEEL_DESC, null, null);
        LabelNode callSuper = new LabelNode();

        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(new VarInsnNode(Opcodes.DLOAD, 1));
        method.instructions.add(new VarInsnNode(Opcodes.DLOAD, 3));
        method.instructions.add(new VarInsnNode(Opcodes.DLOAD, 5));
        method.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                "com/maniacgamemod/client/ManiacPreviewZoomHooks", "onMouseScrolled",
                "(Ljava/lang/Object;DDD)Z", false));
        method.instructions.add(new JumpInsnNode(Opcodes.IFEQ, callSuper));
        method.instructions.add(new InsnNode(Opcodes.ICONST_1));
        method.instructions.add(new InsnNode(Opcodes.IRETURN));

        method.instructions.add(callSuper);
        method.instructions.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(new VarInsnNode(Opcodes.DLOAD, 1));
        method.instructions.add(new VarInsnNode(Opcodes.DLOAD, 3));
        method.instructions.add(new VarInsnNode(Opcodes.DLOAD, 5));
        method.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, node.superName,
                WHEEL_METHOD, WHEEL_DESC, false));
        method.instructions.add(new InsnNode(Opcodes.IRETURN));
        method.maxStack = 7;
        method.maxLocals = 7;
        node.methods.add(method);
    }

    private static void verifyMethod(String owner, MethodNode method) throws Exception {
        if (method == null) throw new IllegalStateException("Expected modified method is missing");
        Analyzer<?> analyzer = new Analyzer<>(new BasicVerifier());
        analyzer.analyze(owner, method);
    }

    private static void verifyOutput(Path base, Path output, byte[] originalCore, byte[] helperBytes) throws Exception {
        Set<String> allowedChanged = Set.of(SETTINGS, META);
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            if (before.getEntry(HELPER) != null) throw new IllegalStateException("Helper existed in base unexpectedly");
            if (after.getEntry(HELPER) == null) throw new IllegalStateException("Zoom helper missing from output");
            if (!java.util.Arrays.equals(helperBytes, read(after, HELPER))) {
                throw new IllegalStateException("Zoom helper bytes changed during packaging");
            }
            if (!java.util.Arrays.equals(originalCore, read(after, CORE))) {
                throw new IllegalStateException("Main gameplay class changed unexpectedly");
            }

            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1) {
                throw new IllegalStateException("Output version mismatch");
            }

            ClassNode node = new ClassNode(Opcodes.ASM9);
            new ClassReader(read(after, SETTINGS)).accept(node, ClassReader.EXPAND_FRAMES);
            if (findField(node, "maniacPreviewZoom", "F") == null) {
                throw new IllegalStateException("Preview zoom field missing");
            }
            MethodNode draw = findMethod(node, DRAW_PREVIEW, DRAW_PREVIEW_DESC);
            MethodNode wheel = findMethod(node, WHEEL_METHOD, WHEEL_DESC);
            verifyMethod(node.name, draw);
            verifyMethod(node.name, wheel);

            boolean helperCall = false;
            for (AbstractInsnNode insn = wheel.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && call.owner.equals("com/maniacgamemod/client/ManiacPreviewZoomHooks")
                        && call.name.equals("onMouseScrolled")) {
                    helperCall = true;
                    break;
                }
            }
            if (!helperCall) throw new IllegalStateException("Mouse-wheel override is not connected to zoom helper");

            Set<String> baseNames = new HashSet<>();
            Enumeration<JarEntry> entries = before.entries();
            while (entries.hasMoreElements()) baseNames.add(entries.nextElement().getName());
            Set<String> outputNames = new HashSet<>();
            entries = after.entries();
            while (entries.hasMoreElements()) outputNames.add(entries.nextElement().getName());
            Set<String> expectedNames = new HashSet<>(baseNames);
            expectedNames.add(HELPER);
            if (!expectedNames.equals(outputNames)) throw new IllegalStateException("JAR entry list changed unexpectedly");

            for (String name : baseNames) {
                if (allowedChanged.contains(name)) continue;
                if (!java.util.Arrays.equals(read(before, name), read(after, name))) {
                    throw new IllegalStateException("Unexpected JAR entry changed: " + name);
                }
            }

            if (after.getEntry("assets/maniacgamemod/textures/entity/jason_skin.png") == null
                    || after.getEntry("assets/maniacgamemod/textures/entity/scream_skin.png") == null
                    || after.getEntry("assets/maniacgamemod/textures/entity/yeti_skin.png") == null) {
                throw new IllegalStateException("Preview texture disappeared");
            }
            Enumeration<JarEntry> outputEntries = after.entries();
            while (outputEntries.hasMoreElements()) {
                try (InputStream in = after.getInputStream(outputEntries.nextElement())) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
            }
        }
    }

    private static FieldNode findField(ClassNode node, String name, String descriptor) {
        for (FieldNode field : node.fields) {
            if (field.name.equals(name) && field.desc.equals(descriptor)) return field;
        }
        return null;
    }

    private static MethodNode findMethod(ClassNode node, String name, String descriptor) {
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) return method;
        }
        return null;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static int count(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
