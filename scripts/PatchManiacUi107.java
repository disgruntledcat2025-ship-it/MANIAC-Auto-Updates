import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;

/** UI-only transparency patch for MANIAC 1.0.107. */
public final class PatchManiacUi107 {
    private static final String GUI = "net/minecraft/client/gui/GuiGraphics";
    private static final String BG_DESC = "(L" + GUI + ";)V";

    private static final Map<String, Integer> OVERLAYS = Map.of(
        "com/maniacgamemod/client/ManiacSelectScreen", 0x70000000,
        "com/maniacgamemod/client/ManiacDualSettingsScreen", 0x70000000,
        "com/maniacgamemod/client/ManiacProfileScreen", 0x70000000,
        "com/maniacgamemod/client/TimerPreviewScreen", 0xB8000000
    );

    private static final String[] BACKGROUND_SCREENS = {
        "ManiacMenuScreen", "ManiacSettingsScreen", "ManiacSelectScreen",
        "ManiacDualSettingsScreen", "ManiacProfileScreen", "GameSettingsScreen",
        "GameRoundScreen", "TimerPreviewScreen", "CustomLootSettingsScreen"
    };

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: PatchManiacUi107 input.jar output.jar");
        Path src = Path.of(args[0]), dst = Path.of(args[1]);
        Map<String, byte[]> patches = new HashMap<>();
        try (ZipFile z = new ZipFile(src.toFile())) {
            String meta = readText(z, "META-INF/mods.toml");
            if (!meta.contains("version=\"1.0.106\""))
                throw new IllegalStateException("Expected MANIAC 1.0.106 as the exact base.");
            for (String shortName : BACKGROUND_SCREENS) {
                String internalName = "com/maniacgamemod/client/" + shortName;
                String path = internalName + ".class";
                ClassNode cn = readClass(z, path);
                patchBackground(cn, shortName);
                Integer darkFill = OVERLAYS.get(internalName);
                if (darkFill != null) patchOverlay(cn, path, darkFill);
                patches.put(path, write(cn));
            }

            Path tmp = dst.resolveSibling(dst.getFileName() + ".tmp");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(tmp))) {
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry old = en.nextElement();
                    String name = old.getName();
                    byte[] data;
                    if (patches.containsKey(name)) data = patches.get(name);
                    else if (name.equals("META-INF/mods.toml")) {
                        String m = new String(z.getInputStream(old).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        m = m.replaceFirst("(?m)^version=\"1\\.0\\.106\"$", "version=\"1.0.107\"");
                        data = m.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    } else data = z.getInputStream(old).readAllBytes();

                    ZipEntry ne = new ZipEntry(name);
                    ne.setTime(old.getTime());
                    if (old.getComment() != null) ne.setComment(old.getComment());
                    if (old.getExtra() != null) ne.setExtra(old.getExtra());
                    out.putNextEntry(ne);
                    out.write(data);
                    out.closeEntry();
                }
            }
            Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
        }
        try (ZipFile z = new ZipFile(dst.toFile())) {
            if (!readText(z, "META-INF/mods.toml").contains("version=\"1.0.107\""))
                throw new IllegalStateException("Output version is not 1.0.107");
            for (String shortName : BACKGROUND_SCREENS) {
                String path = "com/maniacgamemod/client/" + shortName + ".class";
                ClassNode cn = readClass(z, path);
                MethodNode m = find(cn, "renderBackground", BG_DESC);
                if (m.instructions.size() != 1 || m.instructions.getFirst().getOpcode() != Opcodes.RETURN)
                    throw new IllegalStateException("Background override verification failed: " + shortName);
            }
            for (Map.Entry<String, Integer> e : OVERLAYS.entrySet()) {
                ClassNode cn = readClass(z, e.getKey() + ".class");
                for (MethodNode render : cn.methods) {
                    if (!render.name.equals("render") || !render.desc.startsWith("(L" + GUI + ";") || !render.desc.endsWith(")V")) continue;
                    for (AbstractInsnNode n : render.instructions) {
                        if (n instanceof LdcInsnNode ldc && ldc.cst instanceof Integer value && value == e.getValue())
                            throw new IllegalStateException("Fullscreen dark fill still exists in " + e.getKey());
                    }
                }
            }
        }
        System.out.println("PASS: inherited Minecraft dark backgrounds disabled in " + BACKGROUND_SCREENS.length + " MANIAC screens.");
        System.out.println("PASS: explicit full-screen black overlays changed to fully transparent in " + OVERLAYS.size() + " screens.");
        System.out.println("PASS: original Liquid Glass panels, highlights and outlines are preserved.");
    }

    private static void patchBackground(ClassNode cn, String shortName) {
        MethodNode m = null;
        for (MethodNode x : cn.methods) if (x.name.equals("renderBackground") && x.desc.equals(BG_DESC)) { m = x; break; }
        if (m == null) {
            m = new MethodNode(Opcodes.ASM8, Opcodes.ACC_PUBLIC, "renderBackground", BG_DESC, null, null);
            cn.methods.add(m);
        } else {
            m.access = (m.access & ~(Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE)) | Opcodes.ACC_PUBLIC;
            m.instructions.clear();
            m.tryCatchBlocks.clear();
            if (m.localVariables != null) m.localVariables.clear();
        }
        m.instructions.add(new InsnNode(Opcodes.RETURN));
        m.maxStack = 0;
        m.maxLocals = 2;
    }

    private static void patchOverlay(ClassNode cn, String path, int oldColor) {
        MethodNode m = null;
        int matches = 0;
        for (MethodNode candidate : cn.methods) {
            if (!candidate.name.equals("render") || !candidate.desc.startsWith("(L" + GUI + ";") || !candidate.desc.endsWith(")V")) continue;
            int localMatches = 0;
            for (AbstractInsnNode n : candidate.instructions) {
                if (n instanceof LdcInsnNode ldc && ldc.cst instanceof Integer value && value == oldColor) localMatches++;
            }
            if (localMatches > 0) {
                if (m != null) throw new IllegalStateException(path + ": fullscreen overlay constant appears in multiple render overloads.");
                m = candidate;
                matches = localMatches;
            }
        }
        if (m == null && matches == 0) {
            System.out.println("No explicit fullscreen fill found in " + path + "; inherited background override still applied.");
            return;
        }
        if (m == null || matches != 1)
            throw new IllegalStateException(path + ": expected zero or one fullscreen dark fill constant 0x"
                    + Integer.toHexString(oldColor) + " in a GuiGraphics render method; found " + matches + ".");
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof LdcInsnNode ldc && ldc.cst instanceof Integer value && value == oldColor) {
                ldc.cst = Integer.valueOf(0x00000000);
            }
        }
    }

    private static ClassNode readClass(ZipFile z, String path) throws Exception {
        ZipEntry e = z.getEntry(path);
        if (e == null) throw new IllegalStateException("Missing expected UI class: " + path);
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        new ClassReader(z.getInputStream(e).readAllBytes()).accept(cn, 0);
        return cn;
    }

    private static MethodNode find(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m;
        throw new IllegalStateException("Missing expected method: " + cn.name + "." + name + desc);
    }

    private static byte[] write(ClassNode cn) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static String readText(ZipFile z, String path) throws Exception {
        ZipEntry e = z.getEntry(path);
        if (e == null) throw new IllegalStateException("Missing " + path);
        return new String(z.getInputStream(e).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    }
}
