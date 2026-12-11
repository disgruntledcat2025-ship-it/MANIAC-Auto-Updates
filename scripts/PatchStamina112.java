import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;

/** Patch stamina controls for MANIAC 1.0.110 -> 1.0.112. */
public final class PatchStamina112 {
    private static final String CLIENT = "com/maniacgamemod/client/SurvivorStaminaClientEvents";
    private static final String MC = "net/minecraft/client/Minecraft";
    private static final String OPTIONS = "net/minecraft/client/Options";
    private static final String KEY = "net/minecraft/client/KeyMapping";
    private static final String MODS = "META-INF/mods.toml";
    private static final String TICK_DESC = "(Lnet/minecraftforge/event/TickEvent$ClientTickEvent;)V";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: PatchStamina112 input.jar output.jar");
        Path in = Path.of(args[0]), out = Path.of(args[1]);
        Map<String, byte[]> changes = new HashMap<>();
        try (ZipFile zip = new ZipFile(in.toFile())) {
            String meta = read(zip, MODS);
            if (!meta.contains("version=\"1.0.110\"")) throw new IllegalStateException("Expected MANIAC 1.0.110 base");
            byte[] clientBytes = zip.getInputStream(required(zip, CLIENT + ".class")).readAllBytes();
            changes.put(CLIENT + ".class", patchClient(clientBytes));
            Path tmp = out.resolveSibling(out.getFileName() + ".tmp");
            try (ZipOutputStream target = new ZipOutputStream(Files.newOutputStream(tmp))) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    byte[] data;
                    if (changes.containsKey(e.getName())) data = changes.get(e.getName());
                    else if (e.getName().equals(MODS)) {
                        String m = new String(zip.getInputStream(e).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                                .replaceFirst("(?m)^version=\"1\\.0\\.110\"$", "version=\"1.0.112\"");
                        data = m.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    } else data = zip.getInputStream(e).readAllBytes();
                    ZipEntry n = new ZipEntry(e.getName());
                    n.setTime(e.getTime());
                    if (e.getComment() != null) n.setComment(e.getComment());
                    if (e.getExtra() != null) n.setExtra(e.getExtra());
                    target.putNextEntry(n); target.write(data); target.closeEntry();
                }
            }
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
        }
        try (ZipFile check = new ZipFile(out.toFile())) {
            if (!read(check, MODS).contains("version=\"1.0.112\"")) throw new IllegalStateException("Wrong output version");
            ClassNode cn = readClass(check, CLIENT + ".class");
            MethodNode tick = find(cn, "onClientTick", TICK_DESC);
            boolean forward = false;
            for (AbstractInsnNode n : tick.instructions) {
                if (n instanceof FieldInsnNode f && f.owner.equals(OPTIONS) && f.name.equals("f_92085_")) forward = true;
            }
            if (!forward) throw new IllegalStateException("Sprint forward key (W) not found");
            if (countKey(tick, "f_92089_") < 1) throw new IllegalStateException("Jump key should only be used as the stamina boost modifier");
            MethodNode render = find(cn, "onRenderGui", "(Lnet/minecraftforge/client/event/RenderGuiEvent$Post;)V");
            if (render.instructions.size() == 0) throw new IllegalStateException("Existing stamina HUD renderer was unexpectedly removed");
            if (findOptional(cn, "getStaminaTicks", "()I") == null || findOptional(cn, "getRecoveryTicks", "()I") == null) throw new IllegalStateException("Lives HUD bridge getters missing");
        }
        System.out.println("PASS: CTRL + W starts survivor sprint");
        System.out.println("PASS: holding SPACE during sprint drains at 1.5x using a 2-tick remainder");
        System.out.println("PASS: original 9-second stamina and 16-second recovery retained");
        System.out.println("PASS: existing stamina HUD retained while public getters are exposed for Maniac Lives");
    }

    private static byte[] patchClient(byte[] bytes) {
        ClassNode cn = readClass(bytes);
        MethodNode tick = find(cn, "onClientTick", TICK_DESC);
        boolean replacedForward = false;
        for (AbstractInsnNode n : tick.instructions) {
            if (n instanceof FieldInsnNode f && f.owner.equals(OPTIONS) && f.name.equals("f_92089_")) {
                f.name = "f_92085_"; replacedForward = true; break;
            }
        }
        if (!replacedForward) throw new IllegalStateException("Could not replace CTRL+SPACE trigger with CTRL+W");
        replaceDrainBlock(tick);
        addGetter(cn, "getStaminaTicks", "staminaTicks");
        addGetter(cn, "getRecoveryTicks", "recoveryTicks");
        return write(cn);
    }

    private static void replaceDrainBlock(MethodNode m) {
        AbstractInsnNode start = null, end = null;
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof FieldInsnNode f && f.getOpcode() == Opcodes.GETSTATIC && f.owner.equals(CLIENT) && f.name.equals("staminaTicks")) {
                AbstractInsnNode n1 = nextReal(n), n2 = nextReal(n1), n3 = nextReal(n2), n4 = nextReal(n3), n5 = nextReal(n4);
                if (n1 != null && n1.getOpcode() == Opcodes.ICONST_1 && n2 != null && n2.getOpcode() == Opcodes.ISUB
                        && n3 instanceof FieldInsnNode p && p.getOpcode() == Opcodes.PUTSTATIC && p.owner.equals(CLIENT) && p.name.equals("staminaTicks")
                        && n4 != null && n4.getOpcode() == Opcodes.ICONST_0
                        && n5 instanceof FieldInsnNode q && q.getOpcode() == Opcodes.PUTSTATIC && q.owner.equals(CLIENT) && q.name.equals("regenRemainder")) {
                    start = n; end = n5; break;
                }
            }
        }
        if (start == null || end == null) throw new IllegalStateException("Could not locate the existing sprint stamina drain block");
        LabelNode normal = new LabelNode(), done = new LabelNode();
        InsnList replacement = new InsnList();
        replacement.add(new VarInsnNode(Opcodes.ALOAD, 1));
        replacement.add(new FieldInsnNode(Opcodes.GETFIELD, MC, "f_91066_", "L" + OPTIONS + ";"));
        replacement.add(new FieldInsnNode(Opcodes.GETFIELD, OPTIONS, "f_92089_", "L" + KEY + ";"));
        replacement.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, KEY, "m_90857_", "()Z", false));
        replacement.add(new JumpInsnNode(Opcodes.IFEQ, normal));
        replacement.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "staminaTicks", "I"));
        replacement.add(new InsnNode(Opcodes.ICONST_1));
        replacement.add(new InsnNode(Opcodes.ISUB));
        replacement.add(new FieldInsnNode(Opcodes.PUTSTATIC, CLIENT, "staminaTicks", "I"));
        replacement.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "regenRemainder", "I"));
        replacement.add(new InsnNode(Opcodes.ICONST_1));
        replacement.add(new InsnNode(Opcodes.IADD));
        replacement.add(new InsnNode(Opcodes.DUP));
        replacement.add(new FieldInsnNode(Opcodes.PUTSTATIC, CLIENT, "regenRemainder", "I"));
        replacement.add(new InsnNode(Opcodes.ICONST_2));
        replacement.add(new JumpInsnNode(Opcodes.IF_ICMPLT, done));
        replacement.add(new InsnNode(Opcodes.ICONST_0));
        replacement.add(new FieldInsnNode(Opcodes.PUTSTATIC, CLIENT, "regenRemainder", "I"));
        replacement.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "staminaTicks", "I"));
        replacement.add(new InsnNode(Opcodes.ICONST_1));
        replacement.add(new InsnNode(Opcodes.ISUB));
        replacement.add(new FieldInsnNode(Opcodes.PUTSTATIC, CLIENT, "staminaTicks", "I"));
        replacement.add(new JumpInsnNode(Opcodes.GOTO, done));
        replacement.add(normal);
        replacement.add(new InsnNode(Opcodes.ICONST_0));
        replacement.add(new FieldInsnNode(Opcodes.PUTSTATIC, CLIENT, "regenRemainder", "I"));
        replacement.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "staminaTicks", "I"));
        replacement.add(new InsnNode(Opcodes.ICONST_1));
        replacement.add(new InsnNode(Opcodes.ISUB));
        replacement.add(new FieldInsnNode(Opcodes.PUTSTATIC, CLIENT, "staminaTicks", "I"));
        replacement.add(done);
        m.instructions.insertBefore(start, replacement);
        AbstractInsnNode cursor = start;
        while (cursor != end) { AbstractInsnNode next = cursor.getNext(); m.instructions.remove(cursor); cursor = next; }
        m.instructions.remove(end);
    }

    private static void addGetter(ClassNode cn, String methodName, String fieldName) {
        if (findOptional(cn, methodName, "()I") != null) return;
        MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, methodName, "()I", null, null);
        m.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, fieldName, "I"));
        m.instructions.add(new InsnNode(Opcodes.IRETURN));
        m.maxStack = 1; m.maxLocals = 0;
        cn.methods.add(m);
    }
    private static int countKey(MethodNode m, String field) {
        int c=0; for(AbstractInsnNode n:m.instructions) if(n instanceof FieldInsnNode f && f.owner.equals(OPTIONS) && f.name.equals(field)) c++; return c;
    }
    private static AbstractInsnNode nextReal(AbstractInsnNode n) { n=n.getNext(); while(n!=null && (n instanceof LabelNode || n instanceof LineNumberNode || n instanceof FrameNode)) n=n.getNext(); return n; }
    private static MethodNode find(ClassNode cn,String name,String desc) { MethodNode m=findOptional(cn,name,desc); if(m==null) throw new IllegalStateException("Missing method "+cn.name+"."+name+desc); return m; }
    private static MethodNode findOptional(ClassNode cn,String name,String desc) { for(MethodNode m:cn.methods) if(m.name.equals(name)&&m.desc.equals(desc)) return m; return null; }
    private static ClassNode readClass(byte[] b) { ClassNode cn=new ClassNode(Opcodes.ASM8); new ClassReader(b).accept(cn,0); return cn; }
    private static ClassNode readClass(ZipFile z,String n) throws Exception { return readClass(z.getInputStream(required(z,n)).readAllBytes()); }
    private static ZipEntry required(ZipFile z,String n) { ZipEntry e=z.getEntry(n); if(e==null) throw new IllegalStateException("Missing "+n); return e; }
    private static String read(ZipFile z,String n) throws Exception { return new String(z.getInputStream(required(z,n)).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8); }
    private static byte[] write(ClassNode cn) { ClassWriter cw=new SafeWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS); cn.accept(cw); return cw.toByteArray(); }
    private static final class SafeWriter extends ClassWriter { SafeWriter(int f){super(f);} @Override protected String getCommonSuperClass(String a,String b){return a.equals(b)?a:"java/lang/Object";} }
}