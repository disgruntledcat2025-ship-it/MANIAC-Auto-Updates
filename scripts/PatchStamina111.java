import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;

public final class PatchStamina111 {
    private static final String CLIENT = "com/maniacgamemod/client/SurvivorStaminaClientEvents";
    private static final String MC = "net/minecraft/client/Minecraft";
    private static final String OPTIONS = "net/minecraft/client/Options";
    private static final String KEY = "net/minecraft/client/KeyMapping";
    private static final String MODS = "META-INF/mods.toml";
    private static final String TICK_DESC = "(Lnet/minecraftforge/event/TickEvent$ClientTickEvent;)V";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: PatchStamina111 input.jar output.jar");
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
                            .replaceFirst("(?m)^version=\"1\\.0\\.110\"$", "version=\"1.0.111\"");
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
    }

    private static byte[] patchClient(byte[] bytes) {
        ClassNode cn = readClass(bytes);
        MethodNode tick = find(cn, "onClientTick", TICK_DESC);
        boolean replaced = false;
        for (AbstractInsnNode n : tick.instructions) {
            if (n instanceof FieldInsnNode f && f.owner.equals(OPTIONS) && f.name.equals("f_92089_")) {
                f.name = "f_92085_"; replaced = true; break;
            }
        }
        if (!replaced) throw new IllegalStateException("Could not replace CTRL+SPACE with CTRL+W");
        replaceDrainBlock(tick);

        MethodNode render = find(cn, "onRenderGui", "(Lnet/minecraftforge/client/event/RenderGuiEvent$Post;)V");
        render.instructions.clear();
        render.tryCatchBlocks.clear();
        if (render.localVariables != null) render.localVariables.clear();

        addGetter(cn, "getStaminaTicks", "staminaTicks");
        addGetter(cn, "getRecoveryTicks", "recoveryTicks");
        return write(cn);
    }

    private static void replaceDrainBlock(MethodNode m) {
        AbstractInsnNode start = null, end = null;
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof FieldInsnNode f && f.getOpcode() == Opcodes.GETSTATIC && f.owner.equals(CLIENT) && f.name.equals("staminaTicks")) {
                AbstractInsnNode n1=nextReal(n), n2=nextReal(n1), n3=nextReal(n2), n4=nextReal(n3), n5=nextReal(n4);
                if (n1!=null && n1.getOpcode()==Opcodes.ICONST_1 && n2!=null && n2.getOpcode()==Opcodes.ISUB
                    && n3 instanceof FieldInsnNode p && p.getOpcode()==Opcodes.PUTSTATIC && p.owner.equals(CLIENT) && p.name.equals("staminaTicks")
                    && n4!=null && n4.getOpcode()==Opcodes.ICONST_0
                    && n5 instanceof FieldInsnNode q && q.getOpcode()==Opcodes.PUTSTATIC && q.owner.equals(CLIENT) && q.name.equals("regenRemainder")) {
                    start=n; end=n5; break;
                }
            }
        }
        if (start==null || end==null) throw new IllegalStateException("Could not locate sprint stamina decrement");

        LabelNode normal=new LabelNode(), done=new LabelNode();
        InsnList r=new InsnList();
        // The client has already verified active survivor round and sprinting state.
        // Base cost is 1 tick; SPACE adds one extra tick every second boosted tick (1.5x average).
        r.add(new VarInsnNode(Opcodes.ALOAD,1));
        r.add(new FieldInsnNode(Opcodes.GETFIELD,MC,"f_91066_","L"+OPTIONS+";"));
        r.add(new FieldInsnNode(Opcodes.GETFIELD,OPTIONS,"f_92089_","L"+KEY+";"));
        r.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,KEY,"m_90857_","()Z",false));
        r.add(new JumpInsnNode(Opcodes.IFEQ,normal));
        r.add(new FieldInsnNode(Opcodes.GETSTATIC,CLIENT,"staminaTicks","I"));
        r.add(new InsnNode(Opcodes.ICONST_1));
        r.add(new InsnNode(Opcodes.ISUB));
        r.add(new FieldInsnNode(Opcodes.PUTSTATIC,CLIENT,"staminaTicks","I"));
        r.add(new FieldInsnNode(Opcodes.GETSTATIC,CLIENT,"regenRemainder","I"));
        r.add(new InsnNode(Opcodes.ICONST_1));
        r.add(new InsnNode(Opcodes.IADD));
        r.add(new InsnNode(Opcodes.DUP));
        r.add(new FieldInsnNode(Opcodes.PUTSTATIC,CLIENT,"regenRemainder","I"));
        r.add(new InsnNode(Opcodes.ICONST_2));
        r.add(new JumpInsnNode(Opcodes.IF_ICMPLT,done));
        r.add(new InsnNode(Opcodes.ICONST_0));
        r.add(new FieldInsnNode(Opcodes.PUTSTATIC,CLIENT,"regenRemainder","I"));
        r.add(new FieldInsnNode(Opcodes.GETSTATIC,CLIENT,"staminaTicks","I"));
        r.add(new InsnNode(Opcodes.ICONST_1));
        r.add(new InsnNode(Opcodes.ISUB));
        r.add(new FieldInsnNode(Opcodes.PUTSTATIC,CLIENT,"staminaTicks","I"));
        r.add(new JumpInsnNode(Opcodes.GOTO,done));
        r.add(normal);
        r.add(new InsnNode(Opcodes.ICONST_0));
        r.add(new FieldInsnNode(Opcodes.PUTSTATIC,CLIENT,"regenRemainder","I"));
        r.add(new FieldInsnNode(Opcodes.GETSTATIC,CLIENT,"staminaTicks","I"));
        r.add(new InsnNode(Opcodes.ICONST_1));
        r.add(new InsnNode(Opcodes.ISUB));
        r.add(new FieldInsnNode(Opcodes.PUTSTATIC,CLIENT,"staminaTicks","I"));
        r.add(done);
        m.instructions.insertBefore(start,r);
        AbstractInsnNode n=start;
        while(n!=end){AbstractInsnNode next=n.getNext();m.instructions.remove(n);n=next;}
        m.instructions.remove(end);
    }

    private static void addGetter(ClassNode cn,String name,String field) {
        for(MethodNode m:cn.methods) if(m.name.equals(name)&&m.desc.equals("()I")) return;
        MethodNode m=new MethodNode(Opcodes.ACC_PUBLIC|Opcodes.ACC_STATIC,name,"()I",null,null);
        m.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC,CLIENT,field,"I"));
        m.instructions.add(new InsnNode(Opcodes.IRETURN));
        m.maxStack=1; m.maxLocals=0; cn.methods.add(m);
    }
    private static AbstractInsnNode nextReal(AbstractInsnNode n){n=n.getNext();while(n!=null&&(n instanceof LabelNode||n instanceof LineNumberNode||n instanceof FrameNode))n=n.getNext();return n;}
    private static MethodNode find(ClassNode cn,String name,String desc){for(MethodNode m:cn.methods)if(m.name.equals(name)&&m.desc.equals(desc))return m;throw new IllegalStateException("Missing method "+cn.name+"."+name+desc);}
    private static ClassNode readClass(byte[] b){ClassNode c=new ClassNode(Opcodes.ASM8);new ClassReader(b).accept(c,0);return c;}
    private static ZipEntry required(ZipFile z,String n){ZipEntry e=z.getEntry(n);if(e==null)throw new IllegalStateException("Missing "+n);return e;}
    private static String read(ZipFile z,String n)throws Exception{return new String(z.getInputStream(required(z,n)).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
    private static byte[] write(ClassNode cn){ClassWriter w=new SafeWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);cn.accept(w);return w.toByteArray();}
    private static final class SafeWriter extends ClassWriter{SafeWriter(int f){super(f);}@Override protected String getCommonSuperClass(String a,String b){return a.equals(b)?a:"java/lang/Object";}}
}