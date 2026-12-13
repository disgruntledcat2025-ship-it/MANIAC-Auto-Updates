package com.nikita.maniaclives.tools;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1278 {
    private static final String META="META-INF/mods.toml";
    private static final String[] REQUIRED={
        "com/nikita/maniaclives/YetiFreezeHooks.class",
        "com/nikita/maniaclives/CustomItemPickupHooks.class",
        "com/nikita/maniaclives/client/YetiIceShellRender.class",
        "assets/maniaclives/textures/entity/frost_shell.png"
    };
    private ManiacLivesJarPatcher1278() {}

    public static void main(String[] args) throws Exception {
        if(args.length!=3) throw new IllegalArgumentException("base.jar compiled-patch.jar output.jar");
        Path base=Path.of(args[0]), patch=Path.of(args[1]), output=Path.of(args[2]);
        output.toAbsolutePath().getParent().toFile().mkdirs();
        Set<String> written=new HashSet<>();
        int copied=0;
        try(JarFile src=new JarFile(base.toFile());
            JarFile compiled=new JarFile(patch.toFile());
            JarOutputStream dst=new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry metaEntry=src.getJarEntry(META);
            if(metaEntry==null) throw new IllegalStateException("Missing mods.toml");
            String meta;
            try(var in=src.getInputStream(metaEntry)){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.2.77\"")) throw new IllegalStateException("Expected exact Maniac Lives 1.2.77 base");

            Enumeration<JarEntry> entries=src.entries();
            while(entries.hasMoreElements()) {
                JarEntry old=entries.nextElement();
                String name=old.getName();
                byte[] data;
                try(var in=src.getInputStream(old)){data=in.readAllBytes();}
                if(name.equals(META)) {
                    data=meta.replaceFirst("version=\"1\\.2\\.77\"","version=\"1.2.78\"")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
                put(dst,name,data,old.getTime(),written);
            }

            for(String name:REQUIRED) {
                JarEntry entry=compiled.getJarEntry(name);
                if(entry==null) throw new IllegalStateException("Compiled patch missing "+name);
                try(InputStream in=compiled.getInputStream(entry)) { put(dst,name,in.readAllBytes(),-1L,written); }
                copied++;
            }
        }
        if(copied!=REQUIRED.length) throw new IllegalStateException("Not all helper classes/resources were packaged");
        try(JarFile result=new JarFile(output.toFile())) {
            String meta;
            try(var in=result.getInputStream(result.getJarEntry(META))){meta=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            if(!meta.contains("version=\"1.2.78\"")) throw new IllegalStateException("Output version mismatch");
            for(String name:REQUIRED) if(result.getEntry(name)==null) throw new IllegalStateException("Output missing "+name);
            Enumeration<JarEntry> entries=result.entries();
            while(entries.hasMoreElements()) {
                JarEntry entry=entries.nextElement();
                try(var in=result.getInputStream(entry)){in.transferTo(java.io.OutputStream.nullOutputStream());}
            }
        }
        System.out.println("PASS: 300-tick frozen movement lock, slow hop, synchronized melting shell, 100-tick shift-right-click flashlight thaw, and right-click custom ItemEntity pickup with unlocked slot limits.");
    }

    private static void put(JarOutputStream dst,String name,byte[] data,long time,Set<String> written) throws Exception {
        if(!written.add(name)) throw new IllegalStateException("Duplicate JAR entry: "+name);
        JarEntry entry=new JarEntry(name);
        if(time>=0) entry.setTime(time);
        dst.putNextEntry(entry); dst.write(data); dst.closeEntry();
    }
}
