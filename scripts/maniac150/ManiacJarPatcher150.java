package com.maniacgamemod.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacJarPatcher150 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String BASE_VERSION = "1.0.149";
    private static final String NEW_VERSION = "1.0.150";
    private static final String BASE_SHA = "9e20116bb3305bf5dcba3c7510efd92391ac6d6ed19e77043f778e1b94924599";

    private static final String RENDERER = "com/maniacgamemod/client/GeneratorBlockEntityRenderer";
    private static final String RENDERER_CLASS = RENDERER + ".class";
    private static final String MESH = RENDERER + "$ObjMesh";
    private static final String MESH_DESC = "L" + MESH + ";";
    private static final String RESOURCE_MANAGER = "net/minecraft/server/packs/resources/ResourceManager";
    private static final String RELOAD_DESC = "(L" + RESOURCE_MANAGER + ";)V";
    private static final String LISTENER = "com/maniacgamemod/client/GeneratorObjReloadListener";
    private static final String LISTENER_CLASS = LISTENER + ".class";

    private ManiacJarPatcher150() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("base.jar compiled-helper.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path helperJar = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        byte[] baseBytes = Files.readAllBytes(base);
        String sha = hex(MessageDigest.getInstance("SHA-256").digest(baseBytes));
        if (!BASE_SHA.equals(sha)) {
            throw new IllegalStateException("Base JAR SHA-256 mismatch. Expected " + BASE_SHA + ", got " + sha);
        }

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String metadata = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + BASE_VERSION + "\"") != 1
                    || !metadata.contains("modId=\"maniacgamemod\"")) {
                throw new IllegalStateException("Expected exact MANIAC " + BASE_VERSION + " base.");
            }
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        if (original.containsKey(LISTENER_CLASS)) {
            throw new IllegalStateException("Reload listener already exists in base JAR.");
        }
        if (!original.containsKey("assets/maniacgamemod/models/entity/new_generator.obj")
                || !original.containsKey("assets/maniacgamemod/models/entity/new_generator.mtl")) {
            throw new IllegalStateException("Base JAR is missing the generator OBJ or MTL resource.");
        }

        byte[] rendererBytes = require(original, RENDERER_CLASS);
        ClassNode renderer = readClass(rendererBytes);

        FieldNode meshField = findField(renderer, "mesh", MESH_DESC);
        if ((meshField.access & ACC_PRIVATE) == 0
                || (meshField.access & ACC_FINAL) == 0
                || (meshField.access & ACC_STATIC) != 0) {
            throw new IllegalStateException("Unexpected generator mesh field flags: " + meshField.access);
        }
        meshField.access = (meshField.access & ~(ACC_FINAL | ACC_STATIC | ACC_VOLATILE))
                | ACC_PRIVATE | ACC_STATIC | ACC_VOLATILE;

        MethodNode constructor = findMethod(renderer, "<init>",
                "(Lnet/minecraft/client/renderer/blockentity/BlockEntityRendererProvider$Context;)V");
        replaceConstructorBody(constructor);

        MethodNode render = findMethod(renderer, "render",
                "(Lcom/maniacgamemod/block/entity/GeneratorBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V");
        int renderFieldReads = patchRenderMeshReads(render);
        if (renderFieldReads != 2) {
            throw new IllegalStateException("Expected exactly 2 instance mesh reads in render(), patched " + renderFieldReads);
        }

        if (findMethodOrNull(renderer, "reloadMesh", RELOAD_DESC) != null) {
            throw new IllegalStateException("reloadMesh(ResourceManager) already exists.");
        }
        addReloadMeshMethod(renderer);

        byte[] patchedRenderer = writeClass(rendererBytes, renderer);
        result.put(RENDERER_CLASS, patchedRenderer);

        byte[] listenerBytes = patchListenerReloadCallback(readEntry(helperJar, LISTENER_CLASS));
        verifyListenerClass(listenerBytes);
        result.put(LISTENER_CLASS, listenerBytes);

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        String updatedMetadata = metadata.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        if (updatedMetadata.equals(metadata) || count(updatedMetadata, "version=\"" + NEW_VERSION + "\"") != 1) {
            throw new IllegalStateException("Could not update mods.toml to " + NEW_VERSION);
        }
        result.put(META, updatedMetadata.getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                if (!entry.getKey().endsWith("/")) out.write(entry.getValue());
                out.closeEntry();
            }
        }

        verifyOutput(base, output, original);
        System.out.println("PASS: generator OBJ mesh is a shared static volatile cache.");
        System.out.println("PASS: renderer construction no longer loads OBJ/MTL resources.");
        System.out.println("PASS: both render() mesh accesses use GETSTATIC.");
        System.out.println("PASS: reloadMesh(ResourceManager) delegates to the existing ObjMesh.load implementation.");
        System.out.println("PASS: client ResourceManagerReloadListener is registered for resource reloads.");
        System.out.println("PASS: only GeneratorBlockEntityRenderer.class and mods.toml changed; the listener is the only new entry.");
        System.out.println("PASS: OBJ/MTL parser, texture mapping, geometry and render logic remain unchanged.");
    }

    private static void replaceConstructorBody(MethodNode method) {
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        if (method.localVariables != null) method.localVariables.clear();
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;

        method.instructions.add(new VarInsnNode(ALOAD, 0));
        method.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        method.instructions.add(new InsnNode(RETURN));
        method.maxStack = 1;
        method.maxLocals = 2;
    }

    private static int patchRenderMeshReads(MethodNode method) {
        int patched = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
            AbstractInsnNode next = insn.getNext();
            if (insn instanceof FieldInsnNode field
                    && field.getOpcode() == GETFIELD
                    && RENDERER.equals(field.owner)
                    && "mesh".equals(field.name)
                    && MESH_DESC.equals(field.desc)) {
                AbstractInsnNode receiver = previousReal(field);
                if (!(receiver instanceof VarInsnNode load)
                        || load.getOpcode() != ALOAD || load.var != 0) {
                    throw new IllegalStateException("Could not identify this renderer receiver before mesh GETFIELD.");
                }
                method.instructions.remove(receiver);
                method.instructions.set(field,
                        new FieldInsnNode(GETSTATIC, RENDERER, "mesh", MESH_DESC));
                patched++;
            } else if (insn instanceof FieldInsnNode field
                    && field.getOpcode() == PUTFIELD
                    && RENDERER.equals(field.owner)
                    && "mesh".equals(field.name)) {
                throw new IllegalStateException("Unexpected PUTFIELD mesh remains outside the constructor.");
            }
            insn = next;
        }
        return patched;
    }

    private static void addReloadMeshMethod(ClassNode owner) {
        MethodNode method = new MethodNode(ACC_PUBLIC | ACC_STATIC,
                "reloadMesh", RELOAD_DESC, null, null);
        method.instructions.add(new VarInsnNode(ALOAD, 0));
        method.instructions.add(new MethodInsnNode(INVOKESTATIC, MESH, "load",
                "(L" + RESOURCE_MANAGER + ";)" + MESH_DESC, false));
        method.instructions.add(new FieldInsnNode(PUTSTATIC, RENDERER, "mesh", MESH_DESC));
        method.instructions.add(new InsnNode(RETURN));
        owner.methods.add(method);
    }

    private static byte[] patchListenerReloadCallback(byte[] bytes) {
        ClassNode listener = readClass(bytes);
        MethodNode reload = findUniqueMethodByDescriptor(listener, RELOAD_DESC);
        reload.instructions.clear();
        reload.tryCatchBlocks.clear();
        if (reload.localVariables != null) reload.localVariables.clear();
        reload.visibleLocalVariableAnnotations = null;
        reload.invisibleLocalVariableAnnotations = null;

        reload.instructions.add(new VarInsnNode(ALOAD, 1));
        reload.instructions.add(new MethodInsnNode(INVOKESTATIC, RENDERER,
                "reloadMesh", RELOAD_DESC, false));
        reload.instructions.add(new InsnNode(RETURN));
        reload.maxStack = 1;
        reload.maxLocals = 2;
        return writeClass(bytes, listener);
    }

    private static void verifyListenerClass(byte[] bytes) {
        ClassNode listener = readClass(bytes);
        if (!listener.interfaces.contains("net/minecraft/server/packs/resources/ResourceManagerReloadListener")) {
            throw new IllegalStateException("Compiled helper does not implement ResourceManagerReloadListener.");
        }

        boolean subscriber = false;
        if (listener.visibleAnnotations != null) {
            for (AnnotationNode annotation : listener.visibleAnnotations) {
                if ("Lnet/minecraftforge/fml/common/Mod$EventBusSubscriber;".equals(annotation.desc)) {
                    Object values = annotation.values;
                    if (values instanceof List<?> list && list.toString().contains("maniacgamemod")) {
                        subscriber = true;
                    }
                }
            }
        }
        if (!subscriber) throw new IllegalStateException("Listener is missing @Mod.EventBusSubscriber for maniacgamemod.");

        MethodNode register = findMethod(listener, "registerClientReloadListener",
                "(Lnet/minecraftforge/client/event/RegisterClientReloadListenersEvent;)V");
        boolean subscribeEvent = register.visibleAnnotations != null
                && register.visibleAnnotations.stream().anyMatch(a ->
                "Lnet/minecraftforge/eventbus/api/SubscribeEvent;".equals(a.desc));
        if (!subscribeEvent) throw new IllegalStateException("Reload-listener registration method lacks @SubscribeEvent.");

        boolean registerCall = false;
        for (AbstractInsnNode insn = register.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && "net/minecraftforge/client/event/RegisterClientReloadListenersEvent".equals(call.owner)
                    && "registerReloadListener".equals(call.name)) {
                registerCall = true;
            }
        }
        if (!registerCall) throw new IllegalStateException("RegisterClientReloadListenersEvent.registerReloadListener call is missing.");

        MethodNode reload = findMethod(listener, "onResourceManagerReload", RELOAD_DESC);
        boolean reloadCall = false;
        for (AbstractInsnNode insn = reload.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && RENDERER.equals(call.owner)
                    && "reloadMesh".equals(call.name)
                    && RELOAD_DESC.equals(call.desc)) {
                reloadCall = true;
            }
        }
        if (!reloadCall) throw new IllegalStateException("Resource reload callback does not reload the generator mesh.");
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original) throws Exception {
        Set<String> changed = Set.of(META, RENDERER_CLASS);
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            if (after.size() != before.size() + 1) {
                throw new IllegalStateException("Expected exactly one new listener class entry; JAR entries: "
                        + before.size() + " -> " + after.size());
            }

            String metadata = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + NEW_VERSION + "\"") != 1
                    || !metadata.contains("modId=\"maniacgamemod\"")) {
                throw new IllegalStateException("Output MANIAC version/mod metadata mismatch.");
            }

            for (String name : original.keySet()) {
                byte[] actual = read(after, name);
                if (!changed.contains(name) && !Arrays.equals(original.get(name), actual)) {
                    throw new IllegalStateException("Unexpected JAR entry changed: " + name);
                }
            }

            ClassNode renderer = readClass(read(after, RENDERER_CLASS));
            FieldNode mesh = findField(renderer, "mesh", MESH_DESC);
            if ((mesh.access & (ACC_PRIVATE | ACC_STATIC | ACC_VOLATILE))
                    != (ACC_PRIVATE | ACC_STATIC | ACC_VOLATILE)
                    || (mesh.access & ACC_FINAL) != 0) {
                throw new IllegalStateException("Mesh field is not private static volatile.");
            }

            MethodNode ctor = findMethod(renderer, "<init>",
                    "(Lnet/minecraft/client/renderer/blockentity/BlockEntityRendererProvider$Context;)V");
            for (AbstractInsnNode insn = ctor.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && MESH.equals(call.owner) && "load".equals(call.name)) {
                    throw new IllegalStateException("Renderer constructor still loads OBJ mesh.");
                }
            }

            MethodNode render = findMethod(renderer, "render",
                    "(Lcom/maniacgamemod/block/entity/GeneratorBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V");
            int staticReads = 0;
            for (AbstractInsnNode insn = render.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode field
                        && field.getOpcode() == GETSTATIC
                        && RENDERER.equals(field.owner)
                        && "mesh".equals(field.name)
                        && MESH_DESC.equals(field.desc)) staticReads++;
                if (insn instanceof FieldInsnNode field
                        && field.getOpcode() == GETFIELD
                        && RENDERER.equals(field.owner)
                        && "mesh".equals(field.name)) {
                    throw new IllegalStateException("Instance mesh access remains in render().");
                }
            }
            if (staticReads != 2) throw new IllegalStateException("Expected two static mesh reads, found " + staticReads);

            MethodNode reloadMesh = findMethod(renderer, "reloadMesh", RELOAD_DESC);
            boolean objLoad = false;
            for (AbstractInsnNode insn = reloadMesh.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && MESH.equals(call.owner) && "load".equals(call.name)) objLoad = true;
            }
            if (!objLoad) throw new IllegalStateException("reloadMesh does not call ObjMesh.load.");

            verifyListenerClass(read(after, LISTENER_CLASS));

            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static AbstractInsnNode previousReal(AbstractInsnNode insn) {
        AbstractInsnNode current = insn == null ? null : insn.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeClass(byte[] original, ClassNode node) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override protected String getCommonSuperClass(String type1, String type2) {
                try { return super.getCommonSuperClass(type1, type2); }
                catch (Throwable ignored) { return "java/lang/Object"; }
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static FieldNode findField(ClassNode owner, String name, String descriptor) {
        FieldNode found = null;
        for (FieldNode field : owner.fields) {
            if (name.equals(field.name) && descriptor.equals(field.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate field: " + name + descriptor);
                found = field;
            }
        }
        if (found == null) throw new IllegalStateException("Missing field: " + name + descriptor);
        return found;
    }

    private static MethodNode findUniqueMethodByDescriptor(ClassNode owner, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (descriptor.equals(method.desc)) {
                if (found != null) {
                    throw new IllegalStateException("Multiple listener methods have reload callback descriptor " + descriptor);
                }
                found = method;
            }
        }
        if (found == null) {
            throw new IllegalStateException("Missing ResourceManager reload callback with descriptor " + descriptor);
        }
        return found;
    }

    private static MethodNode findMethod(ClassNode owner, String name, String descriptor) {
        MethodNode found = findMethodOrNull(owner, name, descriptor);
        if (found == null) throw new IllegalStateException("Missing method: " + name + descriptor);
        return found;
    }

    private static MethodNode findMethodOrNull(ClassNode owner, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method: " + name + descriptor);
                found = method;
            }
        }
        return found;
    }

    private static byte[] readEntry(Path jarPath, String entryName) throws Exception {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            return read(jar, entryName);
        }
    }

    private static byte[] readEntry(Path jarPath, String entryName, boolean required) throws Exception {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            JarEntry entry = jar.getJarEntry(entryName);
            if (entry == null) {
                if (required) throw new IllegalStateException("Compiled helper JAR missing " + entryName);
                return null;
            }
            try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
        }
    }

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        if (bytes == null) throw new IllegalStateException("Base JAR missing " + name);
        return bytes;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) { return in.readAllBytes(); }
    }

    private static int count(String text, String needle) {
        int count = 0, index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) s.append(String.format("%02x", b & 0xff));
        return s.toString();
    }
}
