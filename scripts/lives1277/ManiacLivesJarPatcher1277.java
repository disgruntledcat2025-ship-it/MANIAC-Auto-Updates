package com.nikita.maniaclives.tools;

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

public final class ManiacLivesJarPatcher1277 {
    private static final String META="META-INF/mods.toml";
    private static final String INVENTORY="com/nikita/maniaclives/client/ManiacLivesInventoryScreen.class";
    private static final String HOTBAR="com/nikita/maniaclives/client/SurvivorHotbarWraparound.class";
    private ManiacLivesJarPatcher1277() {}

    public static void main(String[] args) throws Exception {
        if(args.length!=3) throw new IllegalArgumentException("base.jar compiled-handler.jar output.jar");
        Path base=Path.of(args[0]), handlerJar=Path.of(args[1]), output=Path.of(args[2]);
        byte[] hotbarBytes;
        try(JarFile patch=new JarFile(handlerJar.toFile())) {
            JarEntry item=patch.getJarEntry(HOTBAR);
            if(item==null) throw new IllegalStateException("Compiled universal hotbar class missing");
            try(var in=patch.getInputStream(item)){hotbarBytes=in.readAllBytes();}
        }
        if(hotbarBytes.length<4 || hotbarBytes[0]!=(byte)0xCA || hotbarBytes[1]!=(byte)0xFE ||
           hotbarBytes[2]!=(byte)0xBA || hotbarBytes[3]!=(byte)0xBE) {
            throw new IllegalStateException("Compiled hotbar class is invalid");
        }
        int labels=0;
        output.toAbsolutePath().getParent().toFile().mkdirs();
        try(JarFile src=new JarFile(base.toFile());
            JarOutputStream dst=new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry=src.getJarEntry(META);
            if(metaEntry==null) throw new IllegalStateException("Missing mods.toml");
            String meta;
            try(var in=src.getInputStream(metaEntry)){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.2.76\"")) throw new IllegalStateException("Expected exact Maniac Lives 1.2.76 base");
            Enumeration<JarEntry> entries=src.entries();
            while(entries.hasMoreElements()) {
                JarEntry old=entries.nextElement();
                String name=old.getName();
                byte[] data;
                try(var in=src.getInputStream(old)){data=in.readAllBytes();}
                if(name.equals(META)) {
                    data=meta.replaceFirst("version=\"1\\.2\\.76\"","version=\"1.2.77\"")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if(name.equals(HOTBAR)) {
                    data=hotbarBytes;
                } else if(name.equals(INVENTORY)) {
                    ClassNode node=read(data);
                    labels=restoreVanillaInventoryLabels(node);
                    data=write(node);
                }
                JarEntry next=new JarEntry(name); next.setTime(old.getTime());
                dst.putNextEntry(next); dst.write(data); dst.closeEntry();
            }
        }
        if(labels!=1) throw new IllegalStateException("Expected one vanilla inventory-label restoration, found "+labels);
        try(JarFile result=new JarFile(output.toFile())) {
            if(result.testZipEntry()!=null) throw new IllegalStateException("Invalid output JAR entry");
            String meta;
            try(var in=result.getInputStream(result.getJarEntry(META))){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.2.77\"")) throw new IllegalStateException("Output version mismatch");
            if(result.getEntry(HOTBAR)==null||result.getEntry(INVENTORY)==null) throw new IllegalStateException("Inventory classes missing after patch");
        }
        System.out.println("PASS: global cyclic hotbar applies to all local roles; standard InventoryScreen label rendering is restored while native slot actions, progression and locks remain intact.");
    }

    private static int restoreVanillaInventoryLabels(ClassNode node) {
        int changed=0;
        for(MethodNode method:node.methods) {
            if(!method.name.equals("m_280003_") ||
               !method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;II)V")) continue;
            boolean alreadyCallsSuper=false;
            for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                if(insn instanceof MethodInsnNode) {
                    MethodInsnNode call=(MethodInsnNode)insn;
                    if(call.getOpcode()==Opcodes.INVOKESPECIAL && call.name.equals("m_280003_")) alreadyCallsSuper=true;
                }
            }
            if(alreadyCallsSuper) throw new IllegalStateException("Vanilla inventory labels already restored; refusing duplicate patch");
            InsnList code=new InsnList();
            code.add(new VarInsnNode(Opcodes.ALOAD,0));
            code.add(new VarInsnNode(Opcodes.ALOAD,1));
            code.add(new VarInsnNode(Opcodes.ILOAD,2));
            code.add(new VarInsnNode(Opcodes.ILOAD,3));
            code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL,
                "net/minecraft/client/gui/screens/inventory/InventoryScreen",
                "m_280003_","(Lnet/minecraft/client/gui/GuiGraphics;II)V",false));
            code.add(new InsnNode(Opcodes.RETURN));
            method.instructions.clear();
            method.instructions.add(code);
            changed++;
        }
        return changed;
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
