/**
 * Bytecode/resource patcher for MANIAC 1.0.106.
 * JDK internal ASM is used to keep the patcher dependency-free in CI.
 */
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

public final class PatchManiac106 {
    private static final String OUTER = "com/maniacgamemod/ManiacGameMod";
    private static final String CLIENT = OUTER + "$ClientEvents";
    private static final String RES = "net/minecraft/resources/ResourceLocation";

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Usage: PatchManiac106 input.jar output.jar ice.png");
        Path src = Path.of(args[0]), dst = Path.of(args[1]), icon = Path.of(args[2]);
        byte[] iconBytes = Files.readAllBytes(icon);
        validatePng(iconBytes, "new icicle texture");
        Map<String, byte[]> replacements = new HashMap<>();
        try (ZipFile zf = new ZipFile(src.toFile())) {
            Set<String> names = new HashSet<>();
            zf.stream().forEach(e -> names.add(e.getName()));
            require(names, "META-INF/mods.toml");
            require(names, OUTER + ".class");
            require(names, CLIENT + ".class");
            require(names, "com/maniacgamemod/client/ManiacGuiUtils.class");
            require(names, "com/maniacgamemod/client/ManiacUiBlurEvents.class");
            require(names, "com/maniacgamemod/item/ModItems.class");
            require(names, "com/maniacgamemod/item/YetiSwordSupplier.class");
            require(names, "assets/maniacgamemod/textures/item/icicle_trap.png");
            require(names, "assets/maniacgamemod/textures/gui/menu_panel_black_abyss_overlay.png");

            replacements.put("com/maniacgamemod/client/ManiacGuiUtils.class",
                patchNoOp(zf.getInputStream(zf.getEntry("com/maniacgamemod/client/ManiacGuiUtils.class")).readAllBytes(),
                         "drawLiquidGlassBackdrop", "(Lnet/minecraft/client/gui/GuiGraphics;II)V"));
            replacements.put("com/maniacgamemod/client/ManiacUiBlurEvents.class",
                patchNoOp(zf.getInputStream(zf.getEntry("com/maniacgamemod/client/ManiacUiBlurEvents.class")).readAllBytes(),
                         "isManiacScreen", "(Lnet/minecraft/client/gui/screens/Screen;)Z"));
            replacements.put(CLIENT + ".class",
                patchClient(zf.getInputStream(zf.getEntry(CLIENT + ".class")).readAllBytes()));
            replacements.put(OUTER + ".class",
                patchYetiSwordGrant(zf.getInputStream(zf.getEntry(OUTER + ".class")).readAllBytes()));
            replacements.put("com/maniacgamemod/item/YetiSwordSupplier.class",
                patchYetiSwordSupplier(zf.getInputStream(zf.getEntry("com/maniacgamemod/item/YetiSwordSupplier.class")).readAllBytes()));

            Path temp = dst.resolveSibling(dst.getFileName() + ".tmp");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(temp))) {
                Enumeration<? extends ZipEntry> entries = zf.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry old = entries.nextElement();
                    String name = old.getName();
                    byte[] data;
                    if (replacements.containsKey(name)) {
                        data = replacements.get(name);
                    } else if (name.equals("assets/maniacgamemod/textures/item/icicle_trap.png")
                            || name.equals("assets/maniacgamemod/textures/gui/ability_freeze.png")) {
                        data = iconBytes;
                    } else if (name.equals("META-INF/mods.toml")) {
                        String meta = new String(zf.getInputStream(old).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        if (!meta.contains("version=\"1.0.105\"")) throw new IllegalStateException("Expected mod version 1.0.105 in mods.toml");
                        data = meta.replaceFirst("(?m)^version=\"1\\.0\\.105\"$", "version=\"1.0.106\"").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    } else if (name.equals("assets/maniacgamemod/textures/gui/menu_panel_black_abyss_overlay.png")) {
                        data = clearPngAlpha(zf.getInputStream(old).readAllBytes());
                    } else {
                        data = zf.getInputStream(old).readAllBytes();
                    }
                    ZipEntry e = new ZipEntry(name);
                    e.setTime(old.getTime());
                    if (old.getComment() != null) e.setComment(old.getComment());
                    if (old.getExtra() != null) e.setExtra(old.getExtra());
                    out.putNextEntry(e);
                    out.write(data);
                    out.closeEntry();
                }
                if (!names.contains("assets/maniacgamemod/textures/gui/ability_freeze.png")) {
                    out.putNextEntry(new ZipEntry("assets/maniacgamemod/textures/gui/ability_freeze.png"));
                    out.write(iconBytes);
                    out.closeEntry();
                }
            }
            Files.move(temp, dst, StandardCopyOption.REPLACE_EXISTING);
        }
        try (ZipFile check = new ZipFile(dst.toFile())) {
            validatePng(check.getInputStream(check.getEntry("assets/maniacgamemod/textures/item/icicle_trap.png")).readAllBytes(), "icicle_trap.png");
            validatePng(check.getInputStream(check.getEntry("assets/maniacgamemod/textures/gui/ability_freeze.png")).readAllBytes(), "ability_freeze.png");
            String meta = new String(check.getInputStream(check.getEntry("META-INF/mods.toml")).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (!meta.contains("version=\"1.0.106\"")) throw new IllegalStateException("Output mod version is not 1.0.106");
            BufferedImage overlay = ImageIO.read(check.getInputStream(check.getEntry("assets/maniacgamemod/textures/gui/menu_panel_black_abyss_overlay.png")));
            int maxAlpha = 0;
            for (int y=0; y<overlay.getHeight(); y++) for (int x=0; x<overlay.getWidth(); x++) maxAlpha = Math.max(maxAlpha, (overlay.getRGB(x,y) >>> 24) & 255);
            if (maxAlpha != 0) throw new IllegalStateException("Black Abyss overlay was not fully cleared");
        }
        System.out.println("Patched: fullscreen dark backdrop disabled; standard Minecraft blur disabled for MANIAC screens.");
        System.out.println("Patched: Yeti sword is pulled directly from ModItems.YETI_SWORD RegistryObject and uses SwordItem stats.");
        System.out.println("Patched: Yeti ability icon + Russian caption added to HUD.");
        System.out.println("Assets: custom 32x32 icicle item and ability texture; Black Abyss overlay alpha = 0.");
    }

    private static void require(Set<String> names, String n) {
        if (!names.contains(n)) throw new IllegalStateException("Missing required entry: " + n);
    }

    private static byte[] patchNoOp(byte[] bytes, String methodName, String desc) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        cr.accept(cn, 0);
        MethodNode m = findMethod(cn, methodName, desc);
        m.instructions.clear();
        m.tryCatchBlocks.clear();
        if (m.localVariables != null) m.localVariables.clear();
        m.instructions.add(new InsnNode(desc.endsWith(")Z") ? Opcodes.ICONST_0 : Opcodes.RETURN));
        if (desc.endsWith(")Z")) m.instructions.add(new InsnNode(Opcodes.IRETURN));
        m.maxStack = 1;
        m.maxLocals = desc.contains("GuiGraphics;II") ? 3 : 1;
        return write(cn);
    }

    private static byte[] patchClient(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        cr.accept(cn, 0);
        String fieldDesc = "L" + RES + ";";
        for (FieldNode f : cn.fields) if (f.name.equals("ABILITY_FREEZE_ICON")) throw new IllegalStateException("Freeze field already exists");
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                "ABILITY_FREEZE_ICON", fieldDesc, null, null));

        MethodNode clinit = findMethod(cn, "<clinit>", "()V");
        AbstractInsnNode ret = null;
        for (AbstractInsnNode n : clinit.instructions) if (n.getOpcode() == Opcodes.RETURN) ret = n;
        if (ret == null) throw new IllegalStateException("ClientEvents <clinit> RETURN not found");
        InsnList init = new InsnList();
        init.add(new TypeInsnNode(Opcodes.NEW, RES));
        init.add(new InsnNode(Opcodes.DUP));
        init.add(new LdcInsnNode("maniacgamemod"));
        init.add(new LdcInsnNode("textures/gui/ability_freeze.png"));
        init.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, RES, "<init>", "(Ljava/lang/String;Ljava/lang/String;)V", false));
        init.add(new FieldInsnNode(Opcodes.PUTSTATIC, CLIENT, "ABILITY_FREEZE_ICON", fieldDesc));
        clinit.instructions.insertBefore(ret, init);

        addIconHelper(cn, "getYetiAbilityIcon", fieldDesc);
        addLabelHelper(cn);

        MethodNode render = findMethod(cn, "renderManiacAbility", "(Lnet/minecraft/client/gui/GuiGraphics;)V");
        replaceIconTernary(render);
        addCaption(render);
        return write(cn);
    }

    private static void addIconHelper(ClassNode cn, String name, String fieldDesc) {
        MethodNode m = new MethodNode(Opcodes.ASM8, Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                name, "()L" + RES + ";", null, null);
        InsnList x = m.instructions;
        x.add(new InsnNode(Opcodes.ICONST_3));
        x.add(new TypeInsnNode(Opcodes.ANEWARRAY, RES));
        x.add(new InsnNode(Opcodes.DUP)); x.add(new InsnNode(Opcodes.ICONST_0));
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "ABILITY_SPEED_ICON", fieldDesc)); x.add(new InsnNode(Opcodes.AASTORE));
        x.add(new InsnNode(Opcodes.DUP)); x.add(new InsnNode(Opcodes.ICONST_1));
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "ABILITY_BLINDNESS_ICON", fieldDesc)); x.add(new InsnNode(Opcodes.AASTORE));
        x.add(new InsnNode(Opcodes.DUP)); x.add(new InsnNode(Opcodes.ICONST_2));
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "ABILITY_FREEZE_ICON", fieldDesc)); x.add(new InsnNode(Opcodes.AASTORE));
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "selectedManiacType", "I"));
        x.add(new InsnNode(Opcodes.ICONST_0));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "max", "(II)I", false));
        x.add(new InsnNode(Opcodes.ICONST_2));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "min", "(II)I", false));
        x.add(new InsnNode(Opcodes.AALOAD));
        x.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(m);
    }

    private static void addLabelHelper(ClassNode cn) {
        MethodNode m = new MethodNode(Opcodes.ASM8, Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                "addYetiAbilityLabel", "(Ljava/lang/String;)Ljava/lang/String;", null, null);
        InsnList x = m.instructions;
        x.add(new InsnNode(Opcodes.ICONST_3));
        x.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/String"));
        x.add(new InsnNode(Opcodes.DUP)); x.add(new InsnNode(Opcodes.ICONST_0)); x.add(new VarInsnNode(Opcodes.ALOAD, 0)); x.add(new InsnNode(Opcodes.AASTORE));
        x.add(new InsnNode(Opcodes.DUP)); x.add(new InsnNode(Opcodes.ICONST_1)); x.add(new VarInsnNode(Opcodes.ALOAD, 0)); x.add(new InsnNode(Opcodes.AASTORE));
        x.add(new InsnNode(Opcodes.DUP)); x.add(new InsnNode(Opcodes.ICONST_2));
        x.add(new LdcInsnNode("Заморозка "));
        x.add(new VarInsnNode(Opcodes.ALOAD, 0));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
        x.add(new InsnNode(Opcodes.AASTORE));
        x.add(new FieldInsnNode(Opcodes.GETSTATIC, CLIENT, "selectedManiacType", "I"));
        x.add(new InsnNode(Opcodes.ICONST_0));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "max", "(II)I", false));
        x.add(new InsnNode(Opcodes.ICONST_2));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "min", "(II)I", false));
        x.add(new InsnNode(Opcodes.AALOAD));
        x.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(m);
    }

    private static void replaceIconTernary(MethodNode m) {
        AbstractInsnNode start = null, end = null;
        for (AbstractInsnNode n : m.instructions) {
            if (!(n instanceof FieldInsnNode f) || n.getOpcode() != Opcodes.GETSTATIC || !f.owner.equals(CLIENT) || !f.name.equals("selectedManiacType")) continue;
            AbstractInsnNode a = nextReal(n), b = nextReal(a), c = nextReal(b), d = nextReal(c), e = nextReal(d);
            if (a == null || a.getOpcode() != Opcodes.ICONST_1) continue;
            if (!(b instanceof JumpInsnNode j) || j.getOpcode() != Opcodes.IF_ICMPNE) continue;
            if (!(c instanceof FieldInsnNode cf) || !cf.name.equals("ABILITY_BLINDNESS_ICON")) continue;
            if (!(d instanceof JumpInsnNode dj) || dj.getOpcode() != Opcodes.GOTO) continue;
            if (!(e instanceof FieldInsnNode gf) || !gf.name.equals("ABILITY_SPEED_ICON")) continue;
            start = n; end = e; break;
        }
        if (start == null) throw new IllegalStateException("Could not locate Yeti/Scream/Jason icon selector in renderManiacAbility");
        AbstractInsnNode after = end.getNext();
        InsnList call = new InsnList();
        call.add(new MethodInsnNode(Opcodes.INVOKESTATIC, CLIENT, "getYetiAbilityIcon", "()L" + RES + ";", false));
        AbstractInsnNode n = start;
        while (n != null && n != after) {
            AbstractInsnNode next = n.getNext();
            m.instructions.remove(n);
            n = next;
        }
        if (after == null) m.instructions.add(call);
        else m.instructions.insertBefore(after, call);
    }

    private static void addCaption(MethodNode m) {
        AbstractInsnNode lastStore = null;
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof VarInsnNode v && n.getOpcode() == Opcodes.ASTORE && v.var == 15) lastStore = n;
        }
        AbstractInsnNode merge = nextReal(lastStore);
        if (lastStore == null || !(merge instanceof VarInsnNode a) || a.getOpcode() != Opcodes.ALOAD || a.var != 1)
            throw new IllegalStateException("Ability value merge point not found; cannot add Yeti label");
        InsnList label = new InsnList();
        label.add(new VarInsnNode(Opcodes.ALOAD, 15));
        label.add(new MethodInsnNode(Opcodes.INVOKESTATIC, CLIENT, "addYetiAbilityLabel", "(Ljava/lang/String;)Ljava/lang/String;", false));
        label.add(new VarInsnNode(Opcodes.ASTORE, 15));
        m.instructions.insertBefore(merge, label);
    }

    private static byte[] patchYetiSwordGrant(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        cr.accept(cn, 0);
        MethodNode m = findMethod(cn, "giveYetiEquipment", "(Lnet/minecraft/server/level/ServerPlayer;)V");
        MethodInsnNode target = null;
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof MethodInsnNode call && call.owner.equals(OUTER) && call.name.equals("setItemInHotbarSlot")) { target = call; break; }
        }
        if (target == null) throw new IllegalStateException("Yeti equipment slot helper call not found");
        AbstractInsnNode a = prevReal(target), b = prevReal(a), c = prevReal(b), d = prevReal(c);
        if (a == null || a.getOpcode() != Opcodes.ICONST_1 || !(b instanceof LdcInsnNode id) || !"maniacgamemod:yeti_sword".equals(id.cst)
                || c == null || c.getOpcode() != Opcodes.ICONST_0 || d == null || d.getOpcode() != Opcodes.ALOAD) {
            throw new IllegalStateException("Unexpected Yeti sword grant bytecode; refusing unsafe patch");
        }
        InsnList grant = new InsnList();
        grant.add(new VarInsnNode(Opcodes.ALOAD, 0));
        grant.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/server/level/ServerPlayer", "m_150109_", "()Lnet/minecraft/world/entity/player/Inventory;", false));
        grant.add(new InsnNode(Opcodes.ICONST_0));
        grant.add(new TypeInsnNode(Opcodes.NEW, "net/minecraft/world/item/ItemStack"));
        grant.add(new InsnNode(Opcodes.DUP));
        grant.add(new FieldInsnNode(Opcodes.GETSTATIC, "com/maniacgamemod/item/ModItems", "YETI_SWORD", "Lnet/minecraftforge/registries/RegistryObject;"));
        grant.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraftforge/registries/RegistryObject", "get", "()Ljava/lang/Object;", false));
        grant.add(new TypeInsnNode(Opcodes.CHECKCAST, "net/minecraft/world/item/Item"));
        grant.add(new InsnNode(Opcodes.ICONST_1));
        grant.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "net/minecraft/world/item/ItemStack", "<init>", "(Lnet/minecraft/world/level/ItemLike;I)V", false));
        grant.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/entity/player/Inventory", "m_6836_", "(ILnet/minecraft/world/item/ItemStack;)V", false));
        m.instructions.insertBefore(d, grant);
        m.instructions.remove(d); m.instructions.remove(c); m.instructions.remove(b); m.instructions.remove(a); m.instructions.remove(target);
        return write(cn);
    }

    private static byte[] patchYetiSwordSupplier(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode(Opcodes.ASM8);
        cr.accept(cn, 0);
        MethodNode m = findMethod(cn, "get", "()Lnet/minecraft/world/item/Item;");
        m.instructions.clear();
        m.tryCatchBlocks.clear();
        if (m.localVariables != null) m.localVariables.clear();
        InsnList x = m.instructions;
        x.add(new TypeInsnNode(Opcodes.NEW, "net/minecraft/world/item/SwordItem"));
        x.add(new InsnNode(Opcodes.DUP));
        x.add(new LdcInsnNode(Type.getObjectType("net/minecraft/world/item/Tiers")));
        x.add(new LdcInsnNode("IRON"));
        x.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Enum", "valueOf", "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/Enum;", false));
        x.add(new TypeInsnNode(Opcodes.CHECKCAST, "net/minecraft/world/item/Tier"));
        x.add(new InsnNode(Opcodes.ICONST_3));
        x.add(new LdcInsnNode(-2.4f));
        x.add(new TypeInsnNode(Opcodes.NEW, "net/minecraft/world/item/Item$Properties"));
        x.add(new InsnNode(Opcodes.DUP));
        x.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "net/minecraft/world/item/Item$Properties", "<init>", "()V", false));
        x.add(new InsnNode(Opcodes.ICONST_1));
        x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/item/Item$Properties", "m_41487_", "(I)Lnet/minecraft/world/item/Item$Properties;", false));
        x.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "net/minecraft/world/item/SwordItem", "<init>", "(Lnet/minecraft/world/item/Tier;IFLnet/minecraft/world/item/Item$Properties;)V", false));
        x.add(new InsnNode(Opcodes.ARETURN));
        return write(cn);
    }

    private static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m;
        throw new IllegalStateException("Required method not found: " + cn.name + "." + name + desc);
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode n) {
        if (n == null) return null;
        n = n.getNext();
        while (n != null && (n instanceof LabelNode || n instanceof LineNumberNode || n instanceof FrameNode)) n = n.getNext();
        return n;
    }

    private static AbstractInsnNode prevReal(AbstractInsnNode n) {
        if (n == null) return null;
        n = n.getPrevious();
        while (n != null && (n instanceof LabelNode || n instanceof LineNumberNode || n instanceof FrameNode)) n = n.getPrevious();
        return n;
    }

    private static byte[] write(ClassNode cn) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static byte[] clearPngAlpha(byte[] bytes) throws Exception {
        BufferedImage im = ImageIO.read(new ByteArrayInputStream(bytes));
        if (im == null) throw new IllegalStateException("Invalid black abyss overlay PNG");
        BufferedImage out = new BufferedImage(im.getWidth(), im.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y=0; y<im.getHeight(); y++) for (int x=0; x<im.getWidth(); x++) out.setRGB(x, y, im.getRGB(x, y) & 0x00FFFFFF);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(out, "png", b);
        return b.toByteArray();
    }

    private static void validatePng(byte[] bytes, String label) throws Exception {
        BufferedImage im = ImageIO.read(new ByteArrayInputStream(bytes));
        if (im == null) throw new IllegalStateException(label + " is not a PNG");
        if (im.getWidth() != 32 || im.getHeight() != 32) throw new IllegalStateException(label + " must be 32x32, got " + im.getWidth()+"x"+im.getHeight());
        boolean clear = false;
        for (int y=0; y<im.getHeight(); y++) for (int x=0; x<im.getWidth(); x++) if (((im.getRGB(x,y)>>>24)&255) == 0) clear = true;
        if (!clear) throw new IllegalStateException(label + " needs transparent background");
    }
}
