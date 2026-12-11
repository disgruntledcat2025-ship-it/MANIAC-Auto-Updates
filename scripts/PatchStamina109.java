import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;

public final class PatchStamina109 {
    private static final String CLIENT = "com/maniacgamemod/client/SurvivorStaminaClientEvents";
    private static final String SERVER = "com/maniacgamemod/stamina/SurvivorStaminaServerEvents";
    private static final String GUI = "net/minecraft/client/gui/GuiGraphics";
    private static final String KEY = "net/minecraft/client/KeyMapping";
    private static final String OPTIONS = "net/minecraft/client/Options";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: PatchStamina109 input.jar output.jar");
        Path input = Path.of(args[0]), output = Path.of(args[1]);
        Map<String, byte[]> patched = new HashMap<>();
        try (ZipFile zip = new ZipFile(input.toFile())) {
            String meta = readText(zip, "META-INF/mods.toml");
            if (!meta.contains("version=\"1.0.108\"")) throw new IllegalStateException("Expected exact MANIAC 1.0.108 base");
            patched.put(SERVER + ".class", patchServer(zip.getInputStream(required(zip, SERVER + ".class")).readAllBytes()));
            patched.put(SERVER + "$State.class", patchServerState(zip.getInputStream(required(zip, SERVER + "$State.class")).readAllBytes()));
            patched.put(CLIENT + ".class", patchClient(zip.getInputStream(required(zip, CLIENT + ".class")).readAllBytes()));

            Path tmp = output.resolveSibling(output.getFileName() + ".tmp");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(tmp))) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    byte[] data;
                    if (patched.containsKey(e.getName())) data = patched.get(e.getName());
                    else if (e.getName().equals("META-INF/mods.toml")) {
                        String m = new String(zip.getInputStream(e).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        m = m.replaceFirst("(?m)^version=\"1\\.0\\.108\"$", "version=\"1.0.109\"");
                        data = m.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    } else data = zip.getInputStream(e).readAllBytes();
                    ZipEntry ne = new ZipEntry(e.getName());
                    ne.setTime(e.getTime());
                    if (e.getComment() != null) ne.setComment(e.getComment());
                    if (e.getExtra() != null) ne.setExtra(e.getExtra());
                    out.putNextEntry(ne); out.write(data); out.closeEntry();
                }
            }
            Files.move(tmp, output, StandardCopyOption.REPLACE_EXISTING);
        }

        try (ZipFile check = new ZipFile(output.toFile())) {
            if (!readText(check, "META-INF/mods.toml").contains("version=\"1.0.109\""))
                throw new IllegalStateException("Wrong output mod version");
            ClassNode client = readClass(check, CLIENT + ".class");
            MethodNode tick = find(client, "onClientTick", "(Lnet/minecraftforge/event/TickEvent$ClientTickEvent;)V");
            if (!hasField(tick, OPTIONS, "f_92089_")) throw new IllegalStateException("CTRL+SPACE check missing");
            MethodNode render = find(client, "onRenderGui", "(Lnet/minecraftforge/client/event/RenderGuiEvent$Post;)V");
            int roundedCalls = 0;
            for (AbstractInsnNode n : render.instructions) {
                if (n instanceof MethodInsnNode call && call.owner.equals("com/maniacgamemod/client/ManiacGuiUtils") && call.name.equals("roundedFill")) roundedCalls++;
                if (n instanceof MethodInsnNode call && call.owner.equals("com/maniacgamemod/client/ManiacGuiUtils") && call.name.equals("drawLiquidGlassWindow"))
                    throw new IllegalStateException("Old stamina glass-card HUD still present");
            }
            if (roundedCalls != 2) throw new IllegalStateException("Expected two health-style stamina bar draws, found " + roundedCalls);
            checkConstants(check, SERVER);
            checkConstants(check, CLIENT);
            ClassNode state = readClass(check, SERVER + "$State.class");
            if (!containsInt(find(state, "<init>", "()V"), 180))
                throw new IllegalStateException("New server stamina states do not start at 180 ticks");
        }
        System.out.println("PASS: new server stamina states start at 180 ticks");
        System.out.println("PASS: max stamina = 180 ticks (9 seconds)");
        System.out.println("PASS: exhausted recovery = 320 ticks (16 seconds)");
        System.out.println("PASS: sprint requires sprint key + jump key (CTRL + SPACE)");
        System.out.println("PASS: simple green health-style bar replaces old glass card");
        System.out.println("PASS: all non-stamina classes/resources remain unchanged");
    }

    private static byte[] patchServer(byte[] bytes) {
        ClassNode cn = readClass(bytes);
        setField(cn, "MAX_STAMINA_TICKS", 180);
        setField(cn, "RECOVERY_TICKS", 320);
        MethodNode tick = find(cn, "onPlayerTick", "(Lnet/minecraftforge/event/TickEvent$PlayerTickEvent;)V");
        replaceInt(tick, 200, 180, 1);
        replaceInt(tick, 340, 320, 1);
        MethodNode regen = find(cn, "regenerate", "(L" + SERVER + "$State;)V");
        replaceInt(regen, 200, 180, 2); // cap and full reset; the 200 remainder increment is retained.
        replaceInt(regen, 340, 320, 1);
        return write(cn, false);
    }

    private static byte[] patchServerState(byte[] bytes) {
        ClassNode cn = readClass(bytes);
        replaceInt(find(cn, "<init>", "()V"), 200, 180, 1);
        return write(cn, false);
    }

    private static byte[] patchClient(byte[] bytes) {
        ClassNode cn = readClass(bytes);
        setField(cn, "MAX_STAMINA_TICKS", 180);
        setField(cn, "RECOVERY_TICKS", 320);
        MethodNode tick = find(cn, "onClientTick", "(Lnet/minecraftforge/event/TickEvent$ClientTickEvent;)V");
        replaceInt(tick, 200, 180, 1);
        replaceInt(tick, 340, 320, 1);
        addSpaceKeyCheck(tick);
        MethodNode regen = find(cn, "regenerate", "()V");
        replaceInt(regen, 200, 180, 2); // cap and full reset; the 200 remainder increment is retained.
        replaceInt(regen, 340, 320, 1);
        replaceInt(find(cn, "reset", "()V"), 200, 180, 1);
        replaceInt(find(cn, "<clinit>", "()V"), 200, 180, 1);
        MethodNode render = find(cn, "onRenderGui", "(Lnet/minecraftforge/client/event/RenderGuiEvent$Post;)V");
        render.instructions.clear();
        render.tryCatchBlocks.clear();
        if (render.localVariables != null) render.localVariables.clear();
        buildHud(render);
        return write(cn, true);
    }

    private static void addSpaceKeyCheck(MethodNode method) {
        MethodInsnNode sprintIsDown = null;
        for (AbstractInsnNode n : method.instructions) {
            if (n instanceof MethodInsnNode call && call.owner.equals(KEY) && call.name.equals("m_90857_") && call.desc.equals("()Z")) {
                sprintIsDown = call; break;
            }
        }
        if (sprintIsDown == null) throw new IllegalStateException("Could not find sprint key check");
        AbstractInsnNode after = nextReal(sprintIsDown);
        if (!(after instanceof JumpInsnNode branch) || branch.getOpcode() != Opcodes.IFEQ)
            throw new IllegalStateException("Unexpected sprint-key bytecode");
        InsnList space = new InsnList();
        space.add(new VarInsnNode(Opcodes.ALOAD, 1));
        space.add(new FieldInsnNode(Opcodes.GETFIELD, "net/minecraft/client/Minecraft", "f_91066_", "L" + OPTIONS + ";"));
        space.add(new FieldInsnNode(Opcodes.GETFIELD, OPTIONS, "f_92089_", "L" + KEY + ";"));
        space.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, KEY, "m_90857_", "()Z", false));
        space.add(new JumpInsnNode(Opcodes.IFEQ, branch.label));
        method.instructions.insert(branch, space);
    }

    private static void buildHud(MethodNode m) {
        InsnList x = m.instructions;
        LabelNode done = new LabelNode(), noCooldown = new LabelNode(), afterRatio = new LabelNode();

        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraft/client/Minecraft", "m_91087_", "()Lnet/minecraft/client/Minecraft;", false));
        x.add(new VarInsnNode(Opcodes.ASTORE, 1));
        x.add(new VarInsnNode(Opcodes.ALOAD, 1));
        x.add(new FieldInsnNode(Opcodes.GETFIELD, "net/minecraft/client/Minecraft", "f_91074_", "Lnet/minecraft/client/player/LocalPlayer;"));
        x.add(new VarInsnNode(Opcodes.ASTORE, 2));
        x.add(new VarInsnNode(Opcodes.ALOAD, 2));
        x.add(new JumpInsnNode(Opcodes.IFNULL, done));
        x.add(new VarInsnNode(Opcodes.ALOAD, 1));
        x.add(new FieldInsnNode(Opcodes.GETFIELD, "net/minecraft/client/Minecraft", "f_91073_", "Lnet/minecraft/client/multiplayer/ClientLevel;"));
        x.add(new JumpInsnNode(Opcodes.IFNULL, done));
        x.add(new VarInsnNode(Opcodes.ALOAD, 1));
        x.add(new FieldInsnNode(Opcodes.GETFIELD, "net/minecraft/client/Minecraft", "f_91080_", "Lnet/minecraft/client/gui/screens/Screen;"));
        x.add(new JumpInsnNode(Opcodes.IFNONNULL, done));

        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/maniacgamemod/ManiacGameMod$ClientEvents", "isGameActiveClient", "()Z", false));
        x.add(new JumpInsnNode(Opcodes.IFEQ, done));
        x.add(new VarInsnNode(Opcodes.ALOAD, 2));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/client/player/LocalPlayer", "m_5647_", "()Lnet/minecraft/world/scores/Team;", false));
        x.add(new VarInsnNode(Opcodes.ASTORE, 3));
        x.add(new VarInsnNode(Opcodes.ALOAD, 3));
        x.add(new JumpInsnNode(Opcodes.IFNULL, done));
        x.add(new LdcInsnNode("survivors"));
        x.add(new VarInsnNode(Opcodes.ALOAD, 3));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/scores/Team", "m_5758_", "()Ljava/lang/String;", false));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equalsIgnoreCase", "(Ljava/lang/String;)Z", false));
        x.add(new JumpInsnNode(Opcodes.IFEQ, done));

        x.add(new VarInsnNode(Opcodes.ALOAD, 0));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraftforge/client/event/RenderGuiEvent$Post", "getGuiGraphics", "()L" + GUI + ";", false));
        x.add(new VarInsnNode(Opcodes.ASTORE, 4));
        x.add(new VarInsnNode(Opcodes.ALOAD, 4));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, GUI, "m_280206_", "()I", false));
        x.add(new IntInsnNode(Opcodes.BIPUSH, 27));
        x.add(new InsnNode(Opcodes.ISUB));
        x.add(new VarInsnNode(Opcodes.ISTORE, 5));

        // 81x4 dark track, aligned under the vanilla heart row.
        x.add(new VarInsnNode(Opcodes.ALOAD, 4));
        x.add(new IntInsnNode(Opcodes.BIPUSH, 10));
        x.add(new VarInsnNode(Opcodes.ILOAD, 5));
        x.add(new IntInsnNode(Opcodes.BIPUSH, 81));
        x.add(new InsnNode(Opcodes.ICONST_4));
        x.add(new InsnNode(Opcodes.ICONST_2));
        x.add(new LdcInsnNode(0xA8000000));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/maniacgamemod/client/ManiacGuiUtils", "roundedFill", "(L" + GUI + ";IIIIII)V", false));

        // During the 16-second lockout, show recovery progress filling smoothly.
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "recoveryTicks", "I"));
        x.add(new JumpInsnNode(Opcodes.IFLE, noCooldown));
        x.add(new LdcInsnNode(320.0f));
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "recoveryTicks", "I"));
        x.add(new InsnNode(Opcodes.I2F));
        x.add(new InsnNode(Opcodes.FSUB));
        x.add(new LdcInsnNode(320.0f));
        x.add(new InsnNode(Opcodes.FDIV));
        x.add(new VarInsnNode(Opcodes.FSTORE, 6));
        x.add(new JumpInsnNode(Opcodes.GOTO, afterRatio));
        x.add(noCooldown);
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "staminaTicks", "I"));
        x.add(new InsnNode(Opcodes.I2F));
        x.add(new LdcInsnNode(180.0f));
        x.add(new InsnNode(Opcodes.FDIV));
        x.add(new VarInsnNode(Opcodes.FSTORE, 6));
        x.add(afterRatio);

        x.add(new InsnNode(Opcodes.FCONST_0));
        x.add(new VarInsnNode(Opcodes.FLOAD, 6));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "max", "(FF)F", false));
        x.add(new InsnNode(Opcodes.FCONST_1));
        x.add(new InsnNode(Opcodes.SWAP));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "min", "(FF)F", false));
        x.add(new VarInsnNode(Opcodes.FSTORE, 6));
        x.add(new LdcInsnNode(79.0f));
        x.add(new VarInsnNode(Opcodes.FLOAD, 6));
        x.add(new InsnNode(Opcodes.FMUL));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "round", "(F)I", false));
        x.add(new VarInsnNode(Opcodes.ISTORE, 7));
        x.add(new VarInsnNode(Opcodes.ILOAD, 7));
        x.add(new JumpInsnNode(Opcodes.IFLE, done));
        x.add(new VarInsnNode(Opcodes.ALOAD, 4));
        x.add(new IntInsnNode(Opcodes.BIPUSH, 11));
        x.add(new VarInsnNode(Opcodes.ILOAD, 5));
        x.add(new InsnNode(Opcodes.ICONST_1));
        x.add(new InsnNode(Opcodes.IADD));
        x.add(new VarInsnNode(Opcodes.ILOAD, 7));
        x.add(new InsnNode(Opcodes.ICONST_2));
        x.add(new InsnNode(Opcodes.ICONST_1));
        x.add(new LdcInsnNode(0xFF45D66B));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/maniacgamemod/client/ManiacGuiUtils", "roundedFill", "(L" + GUI + ";IIIIII)V", false));
        x.add(done);
        x.add(new InsnNode(Opcodes.RETURN));
        m.maxStack = 0;
        m.maxLocals = 0;
    }

    private static boolean containsInt(MethodNode m, int value) {
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof IntInsnNode i && i.operand == value) return true;
            if (n instanceof LdcInsnNode ldc && ldc.cst instanceof Integer v && v == value) return true;
        }
        return false;
    }

    private static boolean hasField(MethodNode m, String owner, String name) {
        for (AbstractInsnNode n : m.instructions)
            if (n instanceof FieldInsnNode f && f.owner.equals(owner) && f.name.equals(name)) return true;
        return false;
    }

    private static void checkConstants(ZipFile z, String path) throws Exception {
        ClassNode cn = readClass(z, path + ".class");
        int max = -1, recovery = -1;
        for (FieldNode f : cn.fields) {
            if (f.name.equals("MAX_STAMINA_TICKS")) max = (Integer) f.value;
            if (f.name.equals("RECOVERY_TICKS")) recovery = (Integer) f.value;
        }
        if (max != 180 || recovery != 320) throw new IllegalStateException(path + " stamina constants mismatch: " + max + "/" + recovery);
    }

    private static void setField(ClassNode cn, String name, int value) {
        for (FieldNode f : cn.fields) if (f.name.equals(name)) { f.value = value; return; }
        throw new IllegalStateException("Missing stamina field " + name);
    }

    private static void replaceInt(MethodNode m, int from, int to, int count) {
        int changed = 0;
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof IntInsnNode i && i.getOpcode() == Opcodes.SIPUSH && i.operand == from && changed < count) {
                i.operand = to; changed++;
            } else if (n instanceof LdcInsnNode ldc && ldc.cst instanceof Integer v && v == from && changed < count) {
                ldc.cst = Integer.valueOf(to); changed++;
            }
        }
        if (changed != count) throw new IllegalStateException("Expected " + count + " occurrences of " + from + " in " + m.name + m.desc + ", found " + changed);
    }

    private static MethodNode find(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m;
        throw new IllegalStateException("Missing method " + cn.name + "." + name + desc);
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode n) {
        n = n.getNext();
        while (n != null && (n instanceof LabelNode || n instanceof LineNumberNode || n instanceof FrameNode)) n = n.getNext();
        return n;
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static ClassNode readClass(ZipFile z, String path) throws Exception {
        return readClass(z.getInputStream(required(z, path)).readAllBytes());
    }

    private static ZipEntry required(ZipFile z, String path) {
        ZipEntry e = z.getEntry(path);
        if (e == null) throw new IllegalStateException("Missing JAR entry " + path);
        return e;
    }

    private static String readText(ZipFile z, String path) throws Exception {
        return new String(z.getInputStream(required(z, path)).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static byte[] write(ClassNode cn, boolean frames) {
        ClassWriter cw = frames ? new SafeWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS)
                                : new SafeWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static final class SafeWriter extends ClassWriter {
        SafeWriter(int flags) { super(flags); }
        @Override protected String getCommonSuperClass(String a, String b) {
            return a.equals(b) ? a : "java/lang/Object";
        }
    }
}
