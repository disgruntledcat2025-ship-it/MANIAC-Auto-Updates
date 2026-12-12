package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher131 {
    private static final String GUI = "com/maniacgamemod/client/ManiacGuiUtils.class";
    private static final String MENU = "com/maniacgamemod/client/ManiacMenuScreen.class";
    private static final String HOOKS = "com/maniacgamemod/client/NewYearThemeHooks.class";
    private static final String META = "META-INF/mods.toml";

    private ManiacJarPatcher131() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("base.jar patch.jar output.jar");
        Path base = Path.of(args[0]), patch = Path.of(args[1]), output = Path.of(args[2]);
        Map<String, byte[]> replacements = new HashMap<>();
        try (JarFile p = new JarFile(patch.toFile())) {
            JarEntry e = p.getJarEntry(HOOKS);
            if (e == null) throw new IllegalStateException("Missing NewYearThemeHooks.class");
            try (var in = p.getInputStream(e)) { replacements.put(HOOKS, in.readAllBytes()); }
        }

        int panel = 0, fill = 0, button = 0, backdrop = 0;
        output.toAbsolutePath().getParent().toFile().mkdirs();
        try (JarFile src = new JarFile(base.toFile());
             JarOutputStream dst = new JarOutputStream(Files.newOutputStream(output))) {
            String meta;
            try (var in = src.getInputStream(src.getJarEntry(META))) {
                meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!meta.contains("modId=\"maniacgamemod\"") || !meta.contains("version=\"1.0.130\""))
                throw new IllegalStateException("Expected exact MANIAC 1.0.130 base");

            var entries = src.entries();
            while (entries.hasMoreElements()) {
                JarEntry old = entries.nextElement();
                String name = old.getName();
                if (replacements.containsKey(name)) continue;
                byte[] data;
                try (var in = src.getInputStream(old)) { data = in.readAllBytes(); }
                if (name.equals(META)) {
                    data = meta.replaceFirst("version=\"1\\.0\\.130\"", "version=\"1.0.131\"")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if (name.equals(GUI)) {
                    ClassNode n = read(data);
                    for (MethodNode m : n.methods) {
                        if (m.name.equals("resolveThemeGlassFill") && m.desc.equals("(I)I")) {
                            InsnList p = new InsnList();
                            LabelNode legacy = new LabelNode();
                            p.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS.substring(0, HOOKS.length()-6),
                                    "isNewYear", "()Z", false));
                            p.add(new JumpInsnNode(Opcodes.IFEQ, legacy));
                            p.add(new VarInsnNode(Opcodes.ILOAD, 0));
                            p.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS.substring(0, HOOKS.length()-6),
                                    "mapGlassFill", "(I)I", false));
                            p.add(new InsnNode(Opcodes.IRETURN));
                            p.add(legacy);
                            m.instructions.insert(p);
                            fill++;
                        }
                        if (m.name.equals("blitMenuPanel")
                                && m.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIFLjava/lang/String;)V")) {
                            AbstractInsnNode lastReturn = null;
                            for (AbstractInsnNode i=m.instructions.getFirst(); i!=null; i=i.getNext())
                                if (i.getOpcode()==Opcodes.RETURN) lastReturn=i;
                            if (lastReturn == null) throw new IllegalStateException("blitMenuPanel RETURN missing");
                            InsnList p = new InsnList();
                            p.add(new VarInsnNode(Opcodes.ALOAD,0));
                            p.add(new VarInsnNode(Opcodes.ILOAD,1));
                            p.add(new VarInsnNode(Opcodes.ILOAD,2));
                            p.add(new VarInsnNode(Opcodes.ILOAD,3));
                            p.add(new VarInsnNode(Opcodes.ILOAD,4));
                            p.add(new VarInsnNode(Opcodes.FLOAD,5));
                            p.add(new VarInsnNode(Opcodes.ALOAD,6));
                            p.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS.substring(0, HOOKS.length()-6),
                                    "tintPanel", "(Lnet/minecraft/client/gui/GuiGraphics;IIIIFLjava/lang/String;)V", false));
                            m.instructions.insertBefore(lastReturn,p);
                            panel++;
                        }
                    }
                    data = write(n);
                } else if (name.equals(MENU)) {
                    ClassNode n = read(data);
                    for (MethodNode m : n.methods) {
                        if (m.name.equals("glassButton")
                                && m.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIZ)V")) {
                            LabelNode legacy = new LabelNode();
                            InsnList p = new InsnList();
                            p.add(new VarInsnNode(Opcodes.ALOAD,1));
                            p.add(new VarInsnNode(Opcodes.ILOAD,2));
                            p.add(new VarInsnNode(Opcodes.ILOAD,3));
                            p.add(new VarInsnNode(Opcodes.ILOAD,4));
                            p.add(new VarInsnNode(Opcodes.ILOAD,5));
                            p.add(new VarInsnNode(Opcodes.ILOAD,6));
                            p.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS.substring(0, HOOKS.length()-6),
                                    "drawButton", "(Lnet/minecraft/client/gui/GuiGraphics;IIIIZ)Z", false));
                            p.add(new JumpInsnNode(Opcodes.IFEQ,legacy));
                            p.add(new InsnNode(Opcodes.RETURN));
                            p.add(legacy);
                            m.instructions.insert(p);
                            button++;
                        }
                        if (m.name.equals("drawFullscreenGlass")
                                && m.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;)V")) {
                            LabelNode legacy = new LabelNode();
                            InsnList p = new InsnList();
                            p.add(new VarInsnNode(Opcodes.ALOAD,1));
                            p.add(new VarInsnNode(Opcodes.ALOAD,0));
                            p.add(new FieldInsnNode(Opcodes.GETFIELD,n.name,"f_96543_","I"));
                            p.add(new VarInsnNode(Opcodes.ALOAD,0));
                            p.add(new FieldInsnNode(Opcodes.GETFIELD,n.name,"f_96544_","I"));
                            p.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS.substring(0, HOOKS.length()-6),
                                    "drawFullscreenBackdrop", "(Lnet/minecraft/client/gui/GuiGraphics;II)Z", false));
                            p.add(new JumpInsnNode(Opcodes.IFEQ,legacy));
                            p.add(new InsnNode(Opcodes.RETURN));
                            p.add(legacy);
                            m.instructions.insert(p);
                            backdrop++;
                        }
                    }
                    data = write(n);
                }
                JarEntry next = new JarEntry(name);
                next.setTime(old.getTime());
                dst.putNextEntry(next);
                dst.write(data);
                dst.closeEntry();
            }
            for (var e : replacements.entrySet()) {
                dst.putNextEntry(new JarEntry(e.getKey()));
                dst.write(e.getValue());
                dst.closeEntry();
            }
        }
        if (panel != 1 || fill != 1 || button != 1 || backdrop != 1)
            throw new IllegalStateException("Unexpected hooks panel/fill/button/backdrop="
                    +panel+"/"+fill+"/"+button+"/"+backdrop);
        try (JarFile result = new JarFile(output.toFile())) {
            String meta;
            try (var in = result.getInputStream(result.getJarEntry(META))) {
                meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            if (!meta.contains("version=\"1.0.131\"") || result.getJarEntry(HOOKS)==null)
                throw new IllegalStateException("MANIAC 1.0.131 output validation failed");
        }
        System.out.println("PASS: global NEW YEAR panel tint, shared glass-fill mapping, M menu buttons and fullscreen backdrop.");
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode n = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(n, ClassReader.EXPAND_FRAMES);
        return n;
    }
    private static byte[] write(ClassNode n) {
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        n.accept(w);
        return w.toByteArray();
    }
}
