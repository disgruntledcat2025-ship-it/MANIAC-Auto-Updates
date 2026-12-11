import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;

public final class PatchYetiAssets110 {
    private static final String MOD_BLOCKS = "com/maniacgamemod/block/ModBlocks";
    private static final String MOD_ITEMS = "com/maniacgamemod/item/ModItems";
    private static final String GAME = "com/maniacgamemod/ManiacGameMod";
    private static final String SERVER_EVENTS = GAME + "$ServerEvents";
    private static final String REGISTRY_OBJECT = "net/minecraftforge/registries/RegistryObject";
    private static final String DEFERRED_REGISTER = "net/minecraftforge/registries/DeferredRegister";
    private static final String ITEM = "net/minecraft/world/item/Item";
    private static final String BLOCK = "net/minecraft/world/level/block/Block";
    private static final String ITEMLIKE = "net/minecraft/world/level/ItemLike";
    private static final String INVENTORY = "net/minecraft/world/entity/player/Inventory";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: PatchYetiAssets110 input.jar output.jar");
        Path input = Path.of(args[0]), output = Path.of(args[1]);
        Map<String, byte[]> replacements = new HashMap<>();
        replacements.put(MOD_BLOCKS + ".class", patchRegistration(
            readEntry(input, MOD_BLOCKS + ".class"), MOD_BLOCKS, "BLOCKS",
            "ICICLE_TRAP_BLOCK", "icicle_trap_block", "com/maniacgamemod/block/IcicleTrapBlockSupplier"));
        replacements.put(MOD_ITEMS + ".class", patchRegistration(
            readEntry(input, MOD_ITEMS + ".class"), MOD_ITEMS, "ITEMS",
            "ICICLE_TRAP", "icicle_trap", "com/maniacgamemod/item/IcicleTrapItemSupplier"));
        replacements.put(GAME + ".class", patchYetiEquipment(readEntry(input, GAME + ".class")));
        replacements.put(SERVER_EVENTS + ".class", patchTrapDetection(readEntry(input, SERVER_EVENTS + ".class")));
        replacements.put("com/maniacgamemod/block/IcicleTrapBlockSupplier.class", makeBlockSupplier());
        replacements.put("com/maniacgamemod/item/IcicleTrapItemSupplier.class", makeItemSupplier());

        try (ZipFile zin = new ZipFile(input.toFile())) {
            String meta = readText(zin, "META-INF/mods.toml");
            if (!meta.contains("version=\"1.0.109\""))
                throw new IllegalStateException("Expected exact MANIAC 1.0.109 base.");
            Path temp = output.resolveSibling(output.getFileName() + ".tmp");
            try (ZipOutputStream zout = new ZipOutputStream(Files.newOutputStream(temp))) {
                Enumeration<? extends ZipEntry> entries = zin.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry old = entries.nextElement();
                    String name = old.getName();
                    byte[] data;
                    if (replacements.containsKey(name)) data = replacements.get(name);
                    else if (name.equals("META-INF/mods.toml")) {
                        String m = new String(zin.getInputStream(old).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        m = m.replaceFirst("(?m)^version=\"1\\.0\\.109\"$", "version=\"1.0.110\"");
                        data = m.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    } else data = zin.getInputStream(old).readAllBytes();
                    ZipEntry e = new ZipEntry(name);
                    e.setTime(old.getTime());
                    if (old.getComment() != null) e.setComment(old.getComment());
                    if (old.getExtra() != null) e.setExtra(old.getExtra());
                    zout.putNextEntry(e); zout.write(data); zout.closeEntry();
                }
                for (Map.Entry<String, byte[]> entry : replacements.entrySet()) {
                    if (zin.getEntry(entry.getKey()) == null) {
                        zout.putNextEntry(new ZipEntry(entry.getKey()));
                        zout.write(entry.getValue());
                        zout.closeEntry();
                    }
                }
            }
            Files.move(temp, output, StandardCopyOption.REPLACE_EXISTING);
        }
        System.out.println("PATCHED: ModBlocks owns maniacgamemod:icicle_trap_block.");
        System.out.println("PATCHED: ModItems owns maniacgamemod:icicle_trap as its BlockItem.");
        System.out.println("PATCHED: Yeti loadout gives the custom registered icicle item, not minecraft:pointed_dripstone.");
        System.out.println("PATCHED: trap placement detection recognises maniacgamemod:icicle_trap_block.");
        System.out.println("PATCHED: original 3D sword model remains a resource-side mesh; no combat logic changed.");
    }

    private static byte[] patchRegistration(byte[] bytes, String owner, String registerField,
                                             String newField, String id, String supplier) {
        ClassNode cn = readClass(bytes);
        for (FieldNode f : cn.fields) if (f.name.equals(newField))
            throw new IllegalStateException(owner + " already has field " + newField);
        cn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
            newField, "L" + REGISTRY_OBJECT + ";", null, null));
        MethodNode clinit = find(cn, "<clinit>", "()V");
        AbstractInsnNode ret = null;
        for (AbstractInsnNode n : clinit.instructions) if (n.getOpcode() == Opcodes.RETURN) ret = n;
        if (ret == null) throw new IllegalStateException(owner + " <clinit> RETURN not found.");
        InsnList init = new InsnList();
        init.add(new FieldInsnNode(Opcodes.GETSTATIC, owner, registerField, "L" + DEFERRED_REGISTER + ";"));
        init.add(new LdcInsnNode(id));
        init.add(new TypeInsnNode(Opcodes.NEW, supplier));
        init.add(new InsnNode(Opcodes.DUP));
        init.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, supplier, "<init>", "()V", false));
        init.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, DEFERRED_REGISTER, "register",
            "(Ljava/lang/String;Ljava/util/function/Supplier;)L" + REGISTRY_OBJECT + ";", false));
        init.add(new FieldInsnNode(Opcodes.PUTSTATIC, owner, newField, "L" + REGISTRY_OBJECT + ";"));
        clinit.instructions.insertBefore(ret, init);
        return write(cn);
    }

    private static byte[] patchYetiEquipment(byte[] bytes) {
        ClassNode cn = readClass(bytes);
        MethodNode m = find(cn, "giveYetiEquipment", "(Lnet/minecraft/server/level/ServerPlayer;)V");
        MethodInsnNode oldCall = null;
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof MethodInsnNode call && call.owner.equals(GAME)
                && call.name.equals("setItemInHotbarSlot")) {
                AbstractInsnNode str = prevReal(n);
                if (str instanceof LdcInsnNode ldc && "minecraft:pointed_dripstone".equals(ldc.cst)) {
                    oldCall = call;
                    break;
                }
            }
        }
        if (oldCall == null) throw new IllegalStateException("Yeti equipment pointed-dripstone slot assignment was not found.");
        AbstractInsnNode count = prevReal(oldCall);
        AbstractInsnNode itemId = prevReal(count);
        AbstractInsnNode slot = prevReal(itemId);
        AbstractInsnNode player = prevReal(slot);
        if (!(count instanceof IntInsnNode c && c.operand == 5)
            || !(itemId instanceof LdcInsnNode s && "minecraft:pointed_dripstone".equals(s.cst))
            || slot == null || slot.getOpcode() != Opcodes.ICONST_1
            || player == null || player.getOpcode() != Opcodes.ALOAD)
            throw new IllegalStateException("Unexpected Yeti trap slot assignment bytecode.");
        InsnList replacement = new InsnList();
        replacement.add(new VarInsnNode(Opcodes.ALOAD, 0));
        replacement.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/server/level/ServerPlayer",
            "m_150109_", "()L" + INVENTORY + ";", false));
        replacement.add(new InsnNode(Opcodes.ICONST_1));
        replacement.add(new TypeInsnNode(Opcodes.NEW, "net/minecraft/world/item/ItemStack"));
        replacement.add(new InsnNode(Opcodes.DUP));
        replacement.add(new FieldInsnNode(Opcodes.GETSTATIC, MOD_ITEMS, "ICICLE_TRAP", "L" + REGISTRY_OBJECT + ";"));
        replacement.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, REGISTRY_OBJECT, "get", "()Ljava/lang/Object;", false));
        replacement.add(new TypeInsnNode(Opcodes.CHECKCAST, ITEMLIKE));
        replacement.add(new InsnNode(Opcodes.ICONST_5));
        replacement.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "net/minecraft/world/item/ItemStack",
            "<init>", "(L" + ITEMLIKE + ";I)V", false));
        replacement.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, INVENTORY, "m_6836_",
            "(ILnet/minecraft/world/item/ItemStack;)V", false));
        m.instructions.insertBefore(player, replacement);
        AbstractInsnNode n = player;
        while (n != null) {
            AbstractInsnNode next = n.getNext();
            m.instructions.remove(n);
            if (n == oldCall) break;
            n = next;
        }
        // CustomModelData 12498 belonged to the vanilla pointed-dripstone override; the custom BlockItem has its own model.
        for (AbstractInsnNode cur = m.instructions.getFirst(); cur != null; ) {
            AbstractInsnNode next = cur.getNext();
            if (cur instanceof LdcInsnNode ldc && "CustomModelData".equals(ldc.cst)) {
                AbstractInsnNode tagCall = prevReal(cur);
                AbstractInsnNode receiver = prevReal(tagCall);
                AbstractInsnNode end = nextReal(nextReal(cur));
                if (tagCall instanceof MethodInsnNode call && call.name.equals("m_41784_")
                    && receiver instanceof VarInsnNode load && load.getOpcode() == Opcodes.ALOAD
                    && end instanceof MethodInsnNode put && put.name.equals("m_128405_")) {
                    AbstractInsnNode remove = receiver;
                    while (remove != null) {
                        AbstractInsnNode after = remove.getNext();
                        m.instructions.remove(remove);
                        if (remove == end) break;
                        remove = after;
                    }
                }
                break;
            }
            cur = next;
        }
        return write(cn);
    }

    private static byte[] patchTrapDetection(byte[] bytes) {
        ClassNode cn = readClass(bytes);
        MethodNode m = find(cn, "onTrapPlaced",
            "(Lnet/minecraftforge/event/level/BlockEvent$EntityPlaceEvent;)V");
        int replaced = 0;
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof LdcInsnNode ldc && "minecraft:pointed_dripstone".equals(ldc.cst)) {
                ldc.cst = "maniacgamemod:icicle_trap_block";
                replaced++;
            }
        }
        if (replaced != 1)
            throw new IllegalStateException("Expected exactly one pointed-dripstone trap detector string; found " + replaced);
        return write(cn);
    }

    private static byte[] makeBlockSupplier() {
        String name = "com/maniacgamemod/block/IcicleTrapBlockSupplier";
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER;
        cn.name = name; cn.superName = "java/lang/Object";
        cn.interfaces.add("java/util/function/Supplier");
        MethodNode init = new MethodNode(Opcodes.ASM8, Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        init.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        init.instructions.add(new InsnNode(Opcodes.RETURN)); init.maxStack = 1; init.maxLocals = 1;
        cn.methods.add(init);
        MethodNode get = new MethodNode(Opcodes.ASM8, Opcodes.ACC_PUBLIC, "get", "()Ljava/lang/Object;", null, null);
        InsnList x = get.instructions;
        x.add(new TypeInsnNode(Opcodes.NEW, BLOCK)); x.add(new InsnNode(Opcodes.DUP));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraft/world/level/block/state/BlockBehaviour$Properties",
            "m_284310_", "()Lnet/minecraft/world/level/block/state/BlockBehaviour$Properties;", false));
        x.add(new InsnNode(Opcodes.FCONST_1)); x.add(new LdcInsnNode(3.0f));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/level/block/state/BlockBehaviour$Properties",
            "m_60913_", "(FF)Lnet/minecraft/world/level/block/state/BlockBehaviour$Properties;", false));
        x.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, BLOCK, "<init>",
            "(Lnet/minecraft/world/level/block/state/BlockBehaviour$Properties;)V", false));
        x.add(new InsnNode(Opcodes.ARETURN)); get.maxStack = 4; get.maxLocals = 1;
        cn.methods.add(get);
        return write(cn);
    }

    private static byte[] makeItemSupplier() {
        String name = "com/maniacgamemod/item/IcicleTrapItemSupplier";
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER;
        cn.name = name; cn.superName = "java/lang/Object";
        cn.interfaces.add("java/util/function/Supplier");
        MethodNode init = new MethodNode(Opcodes.ASM8, Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        init.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        init.instructions.add(new InsnNode(Opcodes.RETURN)); init.maxStack = 1; init.maxLocals = 1;
        cn.methods.add(init);
        MethodNode get = new MethodNode(Opcodes.ASM8, Opcodes.ACC_PUBLIC, "get", "()Ljava/lang/Object;", null, null);
        InsnList x = get.instructions;
        x.add(new TypeInsnNode(Opcodes.NEW, "net/minecraft/world/item/BlockItem"));
        x.add(new InsnNode(Opcodes.DUP));
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, MOD_BLOCKS, "ICICLE_TRAP_BLOCK", "L" + REGISTRY_OBJECT + ";"));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, REGISTRY_OBJECT, "get", "()Ljava/lang/Object;", false));
        x.add(new TypeInsnNode(Opcodes.CHECKCAST, BLOCK));
        x.add(new TypeInsnNode(Opcodes.NEW, "net/minecraft/world/item/Item$Properties"));
        x.add(new InsnNode(Opcodes.DUP));
        x.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "net/minecraft/world/item/Item$Properties", "<init>", "()V", false));
        x.add(new InsnNode(Opcodes.ICONST_5));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/item/Item$Properties",
            "m_41487_", "(I)Lnet/minecraft/world/item/Item$Properties;", false));
        x.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "net/minecraft/world/item/BlockItem", "<init>",
            "(L" + BLOCK + ";Lnet/minecraft/world/item/Item$Properties;)V", false));
        x.add(new InsnNode(Opcodes.ARETURN)); get.maxStack = 5; get.maxLocals = 1;
        cn.methods.add(get);
        return write(cn);
    }

    private static byte[] readEntry(Path jar, String path) throws Exception {
        try (ZipFile z = new ZipFile(jar.toFile())) {
            ZipEntry e = z.getEntry(path);
            if (e == null) throw new IllegalStateException("Missing base class " + path);
            return z.getInputStream(e).readAllBytes();
        }
    }

    private static String readText(ZipFile z, String path) throws Exception {
        return new String(z.getInputStream(z.getEntry(path)).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static ClassNode readClass(byte[] b) {
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        new ClassReader(b).accept(cn, 0);
        return cn;
    }

    private static byte[] write(ClassNode cn) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static AbstractInsnNode prevReal(AbstractInsnNode n) {
        if (n == null) return null;
        n = n.getPrevious();
        while (n != null && (n instanceof LabelNode || n instanceof LineNumberNode || n instanceof FrameNode)) n = n.getPrevious();
        return n;
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode n) {
        if (n == null) return null;
        n = n.getNext();
        while (n != null && (n instanceof LabelNode || n instanceof LineNumberNode || n instanceof FrameNode)) n = n.getNext();
        return n;
    }

    private static MethodNode find(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m;
        throw new IllegalStateException("Missing method " + cn.name + "." + name + desc);
    }
}
