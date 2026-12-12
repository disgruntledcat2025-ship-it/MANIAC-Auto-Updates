package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher134 {
    private static final String META="META-INF/mods.toml";
    private static final String SETTINGS="com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String CATALOG="com/maniacgamemod/client/ManiacSkinCatalogScreen.class";
    private ManiacJarPatcher134() {}

    public static void main(String[] args) throws Exception {
        if(args.length!=2) throw new IllegalArgumentException("base.jar output.jar");
        Path base=Path.of(args[0]), output=Path.of(args[1]);
        int previewFallback=0, catalogLevelGuard=0;
        output.toAbsolutePath().getParent().toFile().mkdirs();
        try(JarFile src=new JarFile(base.toFile());
            JarOutputStream dst=new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry=src.getJarEntry(META);
            if(metaEntry==null) throw new IllegalStateException("Missing mods.toml");
            String meta;
            try(var in=src.getInputStream(metaEntry)){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.0.133\"")) throw new IllegalStateException("Expected MANIAC 1.0.133 base");
            Enumeration<JarEntry> entries=src.entries();
            while(entries.hasMoreElements()) {
                JarEntry old=entries.nextElement();
                String name=old.getName();
                byte[] data;
                try(var in=src.getInputStream(old)){data=in.readAllBytes();}
                if(name.equals(META)) {
                    data=meta.replaceFirst("version=\"1\\.0\\.133\"","version=\"1.0.134\"")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if(name.equals(SETTINGS)) {
                    ClassNode node=read(data);
                    previewFallback=forcePreviewFallback(node);
                    data=write(node);
                } else if(name.equals(CATALOG)) {
                    ClassNode node=read(data);
                    catalogLevelGuard=removeUnneededLevelGuard(node);
                    data=write(node);
                }
                JarEntry next=new JarEntry(name); next.setTime(old.getTime());
                dst.putNextEntry(next); dst.write(data); dst.closeEntry();
            }
        }
        if(previewFallback!=1) throw new IllegalStateException("Expected one maniac preview fallback patch, found "+previewFallback);
        if(catalogLevelGuard!=1) throw new IllegalStateException("Expected one skin catalogue world-state guard patch, found "+catalogLevelGuard);
        try(JarFile result=new JarFile(output.toFile())) {
            String meta; try(var in=result.getInputStream(result.getJarEntry(META))){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.0.134\"")) throw new IllegalStateException("Output version mismatch");
            if(result.getEntry(SETTINGS)==null||result.getEntry(CATALOG)==null) throw new IllegalStateException("Patched settings/catalogue classes missing");
            if(result.getEntry("com/maniacgamemod/client/ManiacPatchHelpers.class")==null) throw new IllegalStateException("MANIAC preview helper missing");
        }
        System.out.println("PASS: allow the MPM maniac preview to render when optional launcher/player-info skin overrides are unavailable; keep local skin catalogue populated when a client level is not attached.");
    }

    private static int forcePreviewFallback(ClassNode node) {
        int changed=0;
        for(MethodNode method:node.methods) {
            if(!method.name.equals("renderManiacPreviewModel") ||
               !method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIF)Z")) continue;
            if(method.localVariables==null) throw new IllegalStateException("Preview method has no LocalVariableTable");
            int overrideSlot=-1, changedSlot=-1;
            for(LocalVariableNode local:method.localVariables) {
                if(local.name.equals("launcherOverride")) overrideSlot=local.index;
                if(local.name.equals("vanillaChanged")) changedSlot=local.index;
            }
            if(overrideSlot<0||changedSlot<0) throw new IllegalStateException("Preview local variables not found: launcherOverride="+overrideSlot+", vanillaChanged="+changedSlot);
            for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                if(!(insn instanceof VarInsnNode) || insn.getOpcode()!=Opcodes.ALOAD || ((VarInsnNode)insn).var!=overrideSlot) continue;
                AbstractInsnNode branch=nextCode(insn);
                if(!(branch instanceof JumpInsnNode) || branch.getOpcode()!=Opcodes.IFNONNULL) continue;
                AbstractInsnNode load=nextCode(branch);
                if(!(load instanceof VarInsnNode) || load.getOpcode()!=Opcodes.ILOAD || ((VarInsnNode)load).var!=changedSlot) continue;
                AbstractInsnNode boolBranch=nextCode(load);
                if(!(boolBranch instanceof JumpInsnNode) ||
                   (boolBranch.getOpcode()!=Opcodes.IFEQ && boolBranch.getOpcode()!=Opcodes.IFNE)) continue;
                InsnList forceRenderPath=new InsnList();
                forceRenderPath.add(new InsnNode(Opcodes.ICONST_1));
                forceRenderPath.add(new VarInsnNode(Opcodes.ISTORE,changedSlot));
                method.instructions.insertBefore(insn,forceRenderPath);
                changed++;
            }
        }
        return changed;
    }

    private static int removeUnneededLevelGuard(ClassNode node) {
        int changed=0;
        for(MethodNode method:node.methods) {
            if(!method.name.equals("loadCatalogue") || !method.desc.equals("()V")) continue;
            for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                if(!(insn instanceof FieldInsnNode)) continue;
                FieldInsnNode field=(FieldInsnNode)insn;
                if(field.getOpcode()!=Opcodes.GETFIELD ||
                   !field.owner.equals("net/minecraft/client/Minecraft") ||
                   !field.desc.equals("Lnet/minecraft/client/multiplayer/ClientLevel;")) continue;
                AbstractInsnNode branch=nextCode(insn);
                if(!(branch instanceof JumpInsnNode) ||
                   (branch.getOpcode()!=Opcodes.IFNULL && branch.getOpcode()!=Opcodes.IFNONNULL)) continue;
                JumpInsnNode jump=(JumpInsnNode)branch;
                AbstractInsnNode fallthrough=nextCode(jump);
                AbstractInsnNode target=nextCode(jump.label);
                if(fallthrough!=null && fallthrough.getOpcode()==Opcodes.RETURN &&
                   target!=null && target.getOpcode()!=Opcodes.RETURN) {
                    method.instructions.insertBefore(jump,new InsnNode(Opcodes.POP));
                    method.instructions.set(jump,new JumpInsnNode(Opcodes.GOTO,jump.label));
                } else if(target!=null && target.getOpcode()==Opcodes.RETURN &&
                          fallthrough!=null && fallthrough.getOpcode()!=Opcodes.RETURN) {
                    method.instructions.set(jump,new InsnNode(Opcodes.POP));
                } else {
                    throw new IllegalStateException("Could not identify the level-null early-return branch in loadCatalogue");
                }
                changed++;
            }
        }
        return changed;
    }

    private static AbstractInsnNode nextCode(AbstractInsnNode n) {
        AbstractInsnNode p=n==null?null:n.getNext();
        while(p!=null && (p instanceof LabelNode || p instanceof LineNumberNode || p instanceof FrameNode)) p=p.getNext();
        return p;
    }
    private static ClassNode read(byte[] data) {
        ClassNode node=new ClassNode(Opcodes.ASM9);
        new ClassReader(data).accept(node,ClassReader.EXPAND_FRAMES);
        return node;
    }
    private static byte[] write(ClassNode node) {
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
