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

public final class ManiacJarPatcher132 {
    private static final String GUI="com/maniacgamemod/client/ManiacGuiUtils.class";
    private static final String SKIN="com/maniacgamemod/client/ManiacSkinIntegration.class";
    private static final String HOOKS="com/maniacgamemod/client/NewYearThemeHooks.class";
    private static final String META="META-INF/mods.toml";
    private static final String HOOK_OWNER="com/maniacgamemod/client/NewYearThemeHooks";
    private ManiacJarPatcher132() {}

    public static void main(String[] args) throws Exception {
        if(args.length!=3) throw new IllegalArgumentException("base.jar patch.jar output.jar");
        Path base=Path.of(args[0]), patch=Path.of(args[1]), output=Path.of(args[2]);
        Map<String,byte[]> replacements=new HashMap<>();
        try(JarFile p=new JarFile(patch.toFile())) {
            JarEntry e=p.getJarEntry(HOOKS);
            if(e==null) throw new IllegalStateException("Missing theme hook class");
            try(var in=p.getInputStream(e)){replacements.put(HOOKS,in.readAllBytes());}
        }
        int panel=0,fill=0,preview=0;
        output.toAbsolutePath().getParent().toFile().mkdirs();
        try(JarFile src=new JarFile(base.toFile()); JarOutputStream dst=new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry me=src.getJarEntry(META);
            if(me==null) throw new IllegalStateException("Missing mod metadata");
            String meta;
            try(var in=src.getInputStream(me)){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.0.130\"")) throw new IllegalStateException("Expected MANIAC 1.0.130 base");
            var entries=src.entries();
            while(entries.hasMoreElements()) {
                JarEntry old=entries.nextElement(); String name=old.getName();
                if(replacements.containsKey(name)) continue;
                byte[] data;
                try(var in=src.getInputStream(old)){data=in.readAllBytes();}
                if(name.equals(META)) {
                    data=meta.replaceFirst("version=\"1\\.0\\.130\"","version=\"1.0.132\"")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if(name.equals(GUI)) {
                    ClassNode n=read(data);
                    for(MethodNode m:n.methods) {
                        if(m.name.equals("resolveThemeGlassFill") && m.desc.equals("(I)I")) {
                            InsnList code=new InsnList(); LabelNode oldPath=new LabelNode();
                            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC,HOOK_OWNER,"isNewYear","()Z",false));
                            code.add(new JumpInsnNode(Opcodes.IFEQ,oldPath));
                            code.add(new VarInsnNode(Opcodes.ILOAD,0));
                            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC,HOOK_OWNER,"mapGlassFill","(I)I",false));
                            code.add(new InsnNode(Opcodes.IRETURN)); code.add(oldPath);
                            m.instructions.insert(code); fill++;
                        }
                        if(m.name.equals("blitMenuPanel") &&
                           m.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIFLjava/lang/String;)V")) {
                            AbstractInsnNode ret=null;
                            for(AbstractInsnNode i=m.instructions.getFirst();i!=null;i=i.getNext())
                                if(i.getOpcode()==Opcodes.RETURN) ret=i;
                            if(ret==null) throw new IllegalStateException("blitMenuPanel return missing");
                            InsnList code=new InsnList();
                            code.add(new VarInsnNode(Opcodes.ALOAD,0));
                            code.add(new VarInsnNode(Opcodes.ILOAD,1));
                            code.add(new VarInsnNode(Opcodes.ILOAD,2));
                            code.add(new VarInsnNode(Opcodes.ILOAD,3));
                            code.add(new VarInsnNode(Opcodes.ILOAD,4));
                            code.add(new VarInsnNode(Opcodes.FLOAD,5));
                            code.add(new VarInsnNode(Opcodes.ALOAD,6));
                            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC,HOOK_OWNER,"tintPanel",
                              "(Lnet/minecraft/client/gui/GuiGraphics;IIIIFLjava/lang/String;)V",false));
                            m.instructions.insertBefore(ret,code); panel++;
                        }
                    }
                    data=write(n);
                } else if(name.equals(SKIN)) {
                    ClassNode n=read(data);
                    for(MethodNode m:n.methods) {
                        if(m.name.equals("preview") &&
                           m.desc.equals("(Lcom/mojang/authlib/GameProfile;Lnet/minecraft/resources/ResourceLocation;Ljava/lang/String;)Lcom/maniacgamemod/client/ManiacSkinIntegration$SkinOverride;")) {
                            m.instructions.clear(); m.tryCatchBlocks.clear(); m.localVariables=null;
                            m.instructions.add(new VarInsnNode(Opcodes.ALOAD,0));
                            m.instructions.add(new VarInsnNode(Opcodes.ALOAD,1));
                            m.instructions.add(new VarInsnNode(Opcodes.ALOAD,2));
                            m.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC,n.name,"openOverride",
                              "(Lcom/mojang/authlib/GameProfile;Lnet/minecraft/resources/ResourceLocation;Ljava/lang/String;)Lcom/maniacgamemod/client/ManiacSkinIntegration$SkinOverride;",false));
                            m.instructions.add(new InsnNode(Opcodes.ARETURN));
                            m.maxStack=3; m.maxLocals=3; preview++;
                        }
                    }
                    data=write(n);
                }
                JarEntry next=new JarEntry(name); next.setTime(old.getTime());
                dst.putNextEntry(next); dst.write(data); dst.closeEntry();
            }
            for(var e:replacements.entrySet()){dst.putNextEntry(new JarEntry(e.getKey()));dst.write(e.getValue());dst.closeEntry();}
        }
        if(panel!=1||fill!=1||preview!=1) throw new IllegalStateException("Hook counts panel/fill/preview="+panel+"/"+fill+"/"+preview);
        try(JarFile z=new JarFile(output.toFile())) {
            String meta; try(var in=z.getInputStream(z.getJarEntry(META))){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.0.132\"")||z.getJarEntry(HOOKS)==null) throw new IllegalStateException("Output validation failed");
            if(z.getEntry(SKIN)==null) throw new IllegalStateException("Skin integration class missing");
        }
        System.out.println("PASS: global NEW YEAR panel tint, theme glass fill mapping, restored TLSkinCape preview override; no button rendering hooks installed.");
    }
    private static ClassNode read(byte[] b){ClassNode n=new ClassNode(Opcodes.ASM9);new ClassReader(b).accept(n,ClassReader.EXPAND_FRAMES);return n;}
    private static byte[] write(ClassNode n){ClassWriter w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);n.accept(w);return w.toByteArray();}
}
