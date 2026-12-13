package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher135 {
    private static final String META="META-INF/mods.toml";
    private static final String SETTINGS="com/maniacgamemod/client/ManiacSettingsScreen.class";
    private static final String CORE="com/maniacgamemod/ManiacGameMod.class";
    private static final String PREVIEW_HOOK="com/maniacgamemod/client/ManiacPreviewModelHooks.class";
    private ManiacJarPatcher135() {}

    public static void main(String[] args) throws Exception {
        if(args.length!=3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base=Path.of(args[0]), patch=Path.of(args[1]), output=Path.of(args[2]);
        int previewProfiles=0, batteryPoints=0, yetiProfile=0;
        byte[] previewHook;
        try(JarFile patchJar=new JarFile(patch.toFile())) {
            JarEntry hook=patchJar.getJarEntry(PREVIEW_HOOK);
            if(hook==null) throw new IllegalStateException("Compiled per-character preview hook missing");
            try(var in=patchJar.getInputStream(hook)){previewHook=in.readAllBytes();}
        }
        output.toAbsolutePath().getParent().toFile().mkdirs();
        Set<String> written=new HashSet<>();
        try(JarFile src=new JarFile(base.toFile());
            JarOutputStream dst=new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry=src.getJarEntry(META);
            if(metaEntry==null) throw new IllegalStateException("Missing mods.toml");
            String meta;
            try(var in=src.getInputStream(metaEntry)){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.0.134\"")) throw new IllegalStateException("Expected MANIAC 1.0.134 base");
            Enumeration<JarEntry> entries=src.entries();
            while(entries.hasMoreElements()) {
                JarEntry old=entries.nextElement();
                String name=old.getName();
                byte[] data;
                try(var in=src.getInputStream(old)){data=in.readAllBytes();}
                if(name.equals(META)) {
                    data=meta.replaceFirst("version=\"1\\.0\\.134\"","version=\"1.0.135\"")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if(name.equals(SETTINGS)) {
                    ClassNode node=read(data);
                    previewProfiles=injectPreviewProfiles(node);
                    data=write(node);
                } else if(name.equals(CORE)) {
                    ClassNode node=read(data);
                    batteryPoints=replaceMillBatteryPoints(node);
                    yetiProfile=replaceYetiLiveScale(node);
                    data=write(node);
                }
                put(dst, name, data, old.getTime(), written);
            }
            put(dst, PREVIEW_HOOK, previewHook, -1L, written);
        }
        if(previewProfiles!=1) throw new IllegalStateException("Expected one preview profile injection, found "+previewProfiles);
        if(batteryPoints!=2) throw new IllegalStateException("Expected exactly two Mill battery coordinates to change, found "+batteryPoints);
        if(yetiProfile!=4) throw new IllegalStateException("Expected four Yeti live model scale strings to change, found "+yetiProfile);
        try(JarFile result=new JarFile(output.toFile())) {
            Enumeration<JarEntry> verified=result.entries();
            while(verified.hasMoreElements()) {
                JarEntry entry=verified.nextElement();
                try(var in=result.getInputStream(entry)){in.transferTo(java.io.OutputStream.nullOutputStream());}
            }
            String meta;
            try(var in=result.getInputStream(result.getJarEntry(META))){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.0.135\"")) throw new IllegalStateException("Output version mismatch");
            if(result.getEntry(PREVIEW_HOOK)==null || result.getEntry(SETTINGS)==null || result.getEntry(CORE)==null) {
                throw new IllegalStateException("One or more patched MANIAC classes are missing");
            }
        }
        System.out.println("PASS: preview uses separate Jason/Scream/Yeti MPM silhouettes; only the two Mill battery points are replaced; Yeti live MPM proportions match the Yeti preview.");
    }

    private static int injectPreviewProfiles(ClassNode node) {
        int changed=0;
        for(MethodNode method:node.methods) {
            if(!method.name.equals("renderManiacPreviewModel") ||
               !method.desc.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIIIF)Z")) continue;
            int dataSlot=-1;
            if(method.localVariables!=null) {
                for(LocalVariableNode local:method.localVariables) {
                    if(local.name.equals("data") && local.desc.equals("Lnoppes/mpm/ModelData;")) {
                        dataSlot=local.index; break;
                    }
                }
            }
            if(dataSlot<0) {
                // Fall back to the local immediately storing the MPM ModelData.get result.
                for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                    if(insn instanceof MethodInsnNode) {
                        MethodInsnNode call=(MethodInsnNode)insn;
                        if(call.getOpcode()==Opcodes.INVOKESTATIC && call.owner.equals("noppes/mpm/ModelData") &&
                           call.name.equals("get") && call.desc.equals("(Lnet/minecraft/world/entity/player/Player;)Lnoppes/mpm/ModelData;")) {
                            AbstractInsnNode next=nextCode(insn);
                            if(next instanceof VarInsnNode && next.getOpcode()==Opcodes.ASTORE) dataSlot=((VarInsnNode)next).var;
                            break;
                        }
                    }
                }
            }
            if(dataSlot<0) throw new IllegalStateException("Could not locate MPM ModelData local in renderManiacPreviewModel");
            int insertions=0;
            for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                if(!(insn instanceof TypeInsnNode) || insn.getOpcode()!=Opcodes.NEW ||
                   !((TypeInsnNode)insn).desc.equals("net/minecraft/resources/ResourceLocation")) continue;
                InsnList call=new InsnList();
                call.add(new VarInsnNode(Opcodes.ALOAD,dataSlot));
                call.add(new VarInsnNode(Opcodes.ILOAD,5)); // maniacType argument
                call.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                    "com/maniacgamemod/client/ManiacPreviewModelHooks",
                    "configureModel","(Ljava/lang/Object;I)V",false));
                method.instructions.insertBefore(insn,call);
                insertions++;
                break;
            }
            if(insertions!=1) throw new IllegalStateException("Expected one MPM ResourceLocation point for preview injection, found "+insertions);
            changed++;
        }
        return changed;
    }

    private static int replaceYetiLiveScale(ClassNode node) {
        int changed=0;
        for(MethodNode method:node.methods) {
            if(!method.name.equals("applyYetiModelScale") ||
               !method.desc.equals("(Lnet/minecraft/server/level/ServerPlayer;)V")) continue;
            for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                if(!(insn instanceof LdcInsnNode)) continue;
                LdcInsnNode ldc=(LdcInsnNode)insn;
                if(!(ldc.cst instanceof String)) continue;
                String value=(String)ldc.cst;
                switch(value) {
                    case "1.5043478,1.5043478,1.4065218": ldc.cst="1.35,1.35,1.32"; changed++; break;
                    case "1.7586956,1.6086956,1.8043479": ldc.cst="1.85,1.72,1.90"; changed++; break;
                    case "1.7521740,1.9086957,1.7065217": ldc.cst="1.95,1.95,1.85"; changed++; break;
                    case "1.7586956,1.9086957,1.7065217": ldc.cst="1.80,1.85,1.82"; changed++; break;
                }
            }
        }
        return changed;
    }

    private static int replaceMillBatteryPoints(ClassNode node) {
        int changed=0;
        for(MethodNode method:node.methods) {
            if(!method.name.equals("<clinit>") || !method.desc.equals("()V")) continue;
            for(AbstractInsnNode insn=method.instructions.getFirst();insn!=null;insn=insn.getNext()) {
                if(!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call=(MethodInsnNode)insn;
                if(call.getOpcode()!=Opcodes.INVOKESPECIAL || !call.name.equals("<init>") || !call.desc.equals("(DDD)V")) continue;
                AbstractInsnNode z=previousCode(insn);
                AbstractInsnNode y=previousCode(z);
                AbstractInsnNode x=previousCode(y);
                if(!(x instanceof LdcInsnNode)||!(y instanceof LdcInsnNode)||!(z instanceof LdcInsnNode)) continue;
                Object xv=((LdcInsnNode)x).cst, yv=((LdcInsnNode)y).cst, zv=((LdcInsnNode)z).cst;
                if(!(xv instanceof Double)||!(yv instanceof Double)||!(zv instanceof Double)) continue;
                double dx=(Double)xv, dy=(Double)yv, dz=(Double)zv;
                if(close(dx,54.387)&&close(dy,125.0)&&close(dz,-525.3)) {
                    ((LdcInsnNode)x).cst=53.700d;
                    ((LdcInsnNode)y).cst=131.0d;
                    ((LdcInsnNode)z).cst=-525.454d;
                    changed++;
                } else if(close(dx,53.7)&&close(dy,131.0)&&close(dz,-527.7)) {
                    ((LdcInsnNode)x).cst=53.695d;
                    ((LdcInsnNode)y).cst=131.0d;
                    ((LdcInsnNode)z).cst=-527.700d;
                    changed++;
                }
            }
        }
        return changed;
    }

    private static boolean close(double a,double b) { return Math.abs(a-b)<0.00001d; }
    private static void put(JarOutputStream dst,String name,byte[] data,long time,Set<String> written) throws Exception {
        if(!written.add(name)) throw new IllegalStateException("Duplicate JAR entry: "+name);
        JarEntry entry=new JarEntry(name);
        if(time>=0) entry.setTime(time);
        dst.putNextEntry(entry); dst.write(data); dst.closeEntry();
    }
    private static AbstractInsnNode previousCode(AbstractInsnNode n) {
        AbstractInsnNode p=n==null?null:n.getPrevious();
        while(p!=null && (p instanceof LabelNode || p instanceof LineNumberNode || p instanceof FrameNode)) p=p.getPrevious();
        return p;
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
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
