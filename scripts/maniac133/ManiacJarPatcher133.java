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

public final class ManiacJarPatcher133 {
    private static final String META="META-INF/mods.toml";
    private static final String SETTINGS="com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String OVERLAY="com/maniacgamemod/client/ManualRoleOverlay.class";
    private static final String OVERLAY_OWNER="com/maniacgamemod/client/ManualRoleOverlay";
    private ManiacJarPatcher133() {}

    public static void main(String[] args) throws Exception {
        if(args.length!=2) throw new IllegalArgumentException("base.jar output.jar");
        Path base=Path.of(args[0]), output=Path.of(args[1]);
        int urlFix=0, panelReturns=0, navGeometry=0, accessFix=0;
        output.toAbsolutePath().getParent().toFile().mkdirs();
        try(JarFile src=new JarFile(base.toFile());
            JarOutputStream dst=new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry=src.getJarEntry(META);
            if(metaEntry==null) throw new IllegalStateException("Missing mods.toml");
            String meta;
            try(var in=src.getInputStream(metaEntry)){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.0.132\"")) throw new IllegalStateException("Expected MANIAC 1.0.132 base");
            Enumeration<JarEntry> entries=src.entries();
            while(entries.hasMoreElements()) {
                JarEntry old=entries.nextElement();
                String name=old.getName();
                byte[] data;
                try(var in=src.getInputStream(old)){data=in.readAllBytes();}
                if(name.equals(META)) {
                    data=meta.replaceFirst("version=\"1\\.0\\.132\"","version=\"1.0.133\"")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if(name.equals(SETTINGS)) {
                    ClassNode node=read(data);
                    boolean foundPreview=false, foundHeight=false;
                    for(MethodNode method:node.methods) {
                        if(method.name.equals("renderManiacPreviewModel") &&
                           method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIF)Z")) {
                            foundPreview=true;
                            for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                                if(insn instanceof FieldInsnNode) {
                                    FieldInsnNode field=(FieldInsnNode)insn;
                                    if(field.getOpcode()==Opcodes.PUTFIELD &&
                                       field.name.equals("url") && field.desc.equals("Ljava/lang/String;") &&
                                       field.owner.equals("noppes/mpm/ModelData")) {
                                        AbstractInsnNode previous=previousCode(insn);
                                        if(previous==null) throw new IllegalStateException("ModelData.url value missing");
                                        method.instructions.set(previous,new LdcInsnNode(""));
                                        urlFix++;
                                    }
                                }
                            }
                        }
                        if(method.name.equals("panelHeightForLayout") && method.desc.equals("()I")) {
                            foundHeight=true;
                            for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                                if(insn.getOpcode()==Opcodes.IRETURN) {
                                    LabelNode keepOriginal=new LabelNode();
                                    InsnList code=new InsnList();
                                    code.add(new MethodInsnNode(Opcodes.INVOKESTATIC,OVERLAY_OWNER,"isManualMode","()Z",false));
                                    code.add(new JumpInsnNode(Opcodes.IFEQ,keepOriginal));
                                    code.add(new IntInsnNode(Opcodes.SIPUSH,310));
                                    code.add(new MethodInsnNode(Opcodes.INVOKESTATIC,"java/lang/Math","max","(II)I",false));
                                    code.add(keepOriginal);
                                    method.instructions.insertBefore(insn,code);
                                    panelReturns++;
                                }
                            }
                        }
                    }
                    if(!foundPreview||!foundHeight) throw new IllegalStateException("Settings target method missing");
                    if(urlFix!=1) throw new IllegalStateException("Expected one incorrect ModelData.url assignment, found "+urlFix);
                    data=write(node);
                } else if(name.equals(OVERLAY)) {
                    ClassNode node=read(data);
                    boolean modeMethod=false;
                    for(MethodNode method:node.methods) {
                        if(method.name.equals("isManualMode") && method.desc.equals("()Z")) {
                            method.access=(method.access & ~Opcodes.ACC_PRIVATE) | Opcodes.ACC_PUBLIC;
                            modeMethod=true; accessFix++;
                        }
                        if(method.name.equals("drawPlayersNavigationEntry") ||
                           method.name.equals("drawManualNavigation") ||
                           method.name.equals("handleNavigationClick")) {
                            int a=replaceScaledArgument(method,48,72);
                            int b=replaceScaledArgument(method,26,27);
                            int c=replaceScaledArgument(method,24,26);
                            if(a!=1||b!=1||c!=1) {
                                throw new IllegalStateException("Unexpected nav geometry in "+method.name+": "+a+"/"+b+"/"+c);
                            }
                            navGeometry++;
                        }
                    }
                    if(!modeMethod||accessFix!=1||navGeometry!=3) throw new IllegalStateException("ManualRoleOverlay target methods missing");
                    data=write(node);
                }
                JarEntry next=new JarEntry(name); next.setTime(old.getTime());
                dst.putNextEntry(next); dst.write(data); dst.closeEntry();
            }
        }
        if(panelReturns<1) throw new IllegalStateException("No manual-mode panel-height guards installed");
        try(JarFile result=new JarFile(output.toFile())) {
            String meta; try(var in=result.getInputStream(result.getJarEntry(META))){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.0.133\"")) throw new IllegalStateException("Output version mismatch");
            if(result.getEntry(SETTINGS)==null||result.getEntry(OVERLAY)==null) throw new IllegalStateException("Patched UI classes missing");
            if(result.getEntry("com/maniacgamemod/client/ManiacSkinCatalogScreen.class")==null) throw new IllegalStateException("Skin catalog missing");
        }
        System.out.println("PASS: clear invalid PNG URL from MPM model data; align Players navigation after Interface; expand manual-mode settings panel to prevent overlap.");
    }

    private static int replaceScaledArgument(MethodNode method,int oldValue,int newValue) {
        int changed=0;
        for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
            if(!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call=(MethodInsnNode)insn;
            if(call.getOpcode()!=Opcodes.INVOKESTATIC || !call.owner.equals(OVERLAY_OWNER) ||
               !call.name.equals("scaled") || !call.desc.equals("(Ljava/lang/Object;I)I")) continue;
            AbstractInsnNode arg=previousCode(call);
            Integer value=readInt(arg);
            if(value!=null && value==oldValue) {
                method.instructions.set(arg,integerInsn(newValue));
                changed++;
            }
        }
        return changed;
    }
    private static AbstractInsnNode integerInsn(int value) {
        if(value>=-1 && value<=5) return new InsnNode(value==-1?Opcodes.ICONST_M1:Opcodes.ICONST_0+value);
        if(value>=Byte.MIN_VALUE&&value<=Byte.MAX_VALUE) return new IntInsnNode(Opcodes.BIPUSH,value);
        return new LdcInsnNode(value);
    }
    private static Integer readInt(AbstractInsnNode n) {
        if(n==null) return null;
        int op=n.getOpcode();
        if(op==Opcodes.ICONST_M1) return -1;
        if(op>=Opcodes.ICONST_0&&op<=Opcodes.ICONST_5) return op-Opcodes.ICONST_0;
        if(n instanceof IntInsnNode) return ((IntInsnNode)n).operand;
        if(n instanceof LdcInsnNode && ((LdcInsnNode)n).cst instanceof Integer) return (Integer)((LdcInsnNode)n).cst;
        return null;
    }
    private static AbstractInsnNode previousCode(AbstractInsnNode n) {
        AbstractInsnNode p=n.getPrevious();
        while(p!=null && (p instanceof LabelNode || p instanceof LineNumberNode || p instanceof FrameNode)) p=p.getPrevious();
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
