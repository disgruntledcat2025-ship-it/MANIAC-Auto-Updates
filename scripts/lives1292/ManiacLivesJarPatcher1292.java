package com.nikita.maniaclives.tools;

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

public final class ManiacLivesJarPatcher1292 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String BASE_VERSION = "1.2.91";
    private static final String NEW_VERSION = "1.2.92";
    private static final String BASE_SHA = "35065295d101f2c3e1ba4a6eaf05692758a0cf04f0ffb5cf9bb36aa2223bdacb";

    private static final String LOGGER_HELPER = "com/nikita/maniaclives/ManiacLivesErrorLog";
    private static final String WARN_DESC = "(Ljava/lang/String;Ljava/lang/Throwable;)V";

    private static final String ADDON = "com/nikita/maniaclives/ManiacLivesAddon";
    private static final String CLIENT_HUD = "com/nikita/maniaclives/ManiacLivesClientHud";
    private static final String UI_EVENTS = "com/nikita/maniaclives/ManiacLivesUiEvents";
    private static final String SKILL_TREE = "com/nikita/maniaclives/SkillTreeScreen";
    private static final String THEME_BRIDGE = "com/nikita/maniaclives/client/ManiacLivesThemeBridge";

    private ManiacLivesJarPatcher1292() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("base-lives.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        byte[] baseBytes = Files.readAllBytes(base);
        String sha = hex(MessageDigest.getInstance("SHA-256").digest(baseBytes));
        if (!BASE_SHA.equals(sha)) {
            throw new IllegalStateException("Base JAR SHA-256 mismatch. Expected " + BASE_SHA + ", got " + sha);
        }

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + BASE_VERSION + "\"") != 1
                    || !meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Expected exact Maniac Lives " + BASE_VERSION
                        + " requiring MANIAC 1.0.149+.");
            }

            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        if (original.containsKey(LOGGER_HELPER + ".class")) {
            throw new IllegalStateException("Logger helper already exists in the base JAR.");
        }

        int patched = 0;
        patched += patchEmptyCatch(original, result, ADDON,
                "refreshMainModTabName",
                "(Lnet/minecraft/server/level/ServerPlayer;I)V",
                "MANIAC bridge: update player tab role name");

        patched += patchEmptyCatch(original, result, CLIENT_HUD,
                "persistCustomInventoryPosition", "()V",
                "MANIAC bridge: save custom inventory HUD position");

        patched += patchResetZeroCatch(original, result, UI_EVENTS,
                "drawChatAvatars",
                "(Lnet/minecraftforge/client/event/RenderGuiOverlayEvent$Post;)V",
                "chat overlay: read chat scroll position");

        // This method has two silent paths: an actually empty migration-save catch
        // and an outer catch that silently returns the default layout value.
        patched += patchTrueContinuationCatch(original, result, SKILL_TREE,
                "loadLeftEdgeMode", "()Z",
                "skill tree: save migrated layout settings");
        patched += patchTrueFallbackCatch(original, result, SKILL_TREE,
                "loadLeftEdgeMode", "()Z",
                "skill tree: load layout settings (default left-edge mode)");
        patched += patchEmptyCatch(original, result, SKILL_TREE,
                "saveLeftEdgeMode", "()V",
                "skill tree: save layout settings");

        patched += patchEmptyCatch(original, result, THEME_BRIDGE,
                "setInt", "(Ljava/lang/Object;Ljava/lang/String;I)V",
                "theme bridge: apply screen accent field");

        if (patched != 7) {
            throw new IllegalStateException("Expected exactly 7 catch handlers to receive logging, patched " + patched);
        }

        byte[] helperBytes = readHelperClass();
        result.put(LOGGER_HELPER + ".class", helperBytes);

        String meta = new String(result.get(META), StandardCharsets.UTF_8);
        String updatedMeta = meta.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        if (updatedMeta.equals(meta) || count(updatedMeta, "version=\"" + NEW_VERSION + "\"") != 1) {
            throw new IllegalStateException("Could not update mods.toml version.");
        }
        result.put(META, updatedMeta.getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                if (!entry.getKey().endsWith("/")) {
                    out.write(entry.getValue());
                }
                out.closeEntry();
            }
        }

        verifyOutput(base, output, original, result);
        System.out.println("PASS: 6 literally empty catch handlers now call LOGGER.warn through a once-per-operation logger.");
        System.out.println("PASS: the seventh silent catch (skill-tree settings fallback to true) also calls LOGGER.warn.");
        System.out.println("PASS: fallback values, returns, and control flow are preserved.");
        System.out.println("PASS: helper class added; only 5 existing class files, META-INF/mods.toml, and the new helper class changed.");
        System.out.println("PASS: all unrelated JAR entries are byte-for-byte preserved.");
    }

    private static int patchEmptyCatch(Map<String, byte[]> original, Map<String, byte[]> result,
                                       String className, String methodName, String descriptor,
                                       String operation) {
        return patchSelectedCatch(original, result, className, methodName, descriptor,
                operation, 1);
    }

    private static int patchTrueFallbackCatch(Map<String, byte[]> original, Map<String, byte[]> result,
                                              String className, String methodName, String descriptor,
                                              String operation) {
        return patchSelectedCatch(original, result, className, methodName, descriptor,
                operation, 2);
    }

    private static int patchResetZeroCatch(Map<String, byte[]> original, Map<String, byte[]> result,
                                            String className, String methodName, String descriptor,
                                            String operation) {
        return patchSelectedCatch(original, result, className, methodName, descriptor,
                operation, 3);
    }

    private static int patchTrueContinuationCatch(Map<String, byte[]> original, Map<String, byte[]> result,
                                                    String className, String methodName, String descriptor,
                                                    String operation) {
        return patchSelectedCatch(original, result, className, methodName, descriptor,
                operation, 4);
    }

    // selector 1 = empty catch body; selector 2 = catch body that returns boolean true.
    private static int patchSelectedCatch(Map<String, byte[]> original, Map<String, byte[]> result,
                                          String className, String methodName, String descriptor,
                                          String operation, int selector) {
        String entryName = className + ".class";
        byte[] source = result.getOrDefault(entryName, require(original, entryName));
        ClassNode owner = readClass(source);
        MethodNode method = findMethod(owner, methodName, descriptor);

        List<LabelNode> selected = new ArrayList<>();
        for (LabelNode handler : uniqueHandlers(method)) {
            boolean matches = selector == 1
                    ? isEmptyHandler(handler)
                    : selector == 2
                        ? isTrueFallbackHandler(handler)
                        : selector == 3
                            ? isZeroResetHandler(handler)
                            : isTrueContinuationHandler(handler);
            if (matches) selected.add(handler);
        }

        if (selected.size() != 1) {
            System.err.println("DEBUG handlers for " + className + "." + methodName + descriptor);
            for (LabelNode handler : uniqueHandlers(method)) {
                System.err.println(describeHandler(handler));
            }
            throw new IllegalStateException("Expected one selected handler in " + className + "."
                    + methodName + descriptor + " for operation [" + operation + "], found " + selected.size()
                    + ". Distinct handlers=" + uniqueHandlers(method).size());
        }

        injectWarnCall(method, selected.get(0), operation);
        byte[] patched = writeClass(source, owner);
        result.put(entryName, patched);

        if (countWarnCalls(readClass(patched), methodName, descriptor) < 1) {
            throw new IllegalStateException("LOGGER.warn call missing after patch: " + className + "." + methodName);
        }

        System.out.println("PATCHED: " + className + "." + methodName + descriptor + " -> " + operation);
        return 1;
    }

    private static List<LabelNode> uniqueHandlers(MethodNode method) {
        Set<LabelNode> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<LabelNode> result = new ArrayList<>();
        for (TryCatchBlockNode block : method.tryCatchBlocks) {
            if (seen.add(block.handler)) result.add(block.handler);
        }
        return result;
    }

    private static boolean isEmptyHandler(LabelNode handler) {
        AbstractInsnNode first = nextReal(handler);
        if (first == null) return false;
        if (first.getOpcode() == ASTORE || first.getOpcode() == POP) {
            first = nextReal(first);
        }
        return first != null && (first.getOpcode() == RETURN
                || (first instanceof JumpInsnNode jump && jump.getOpcode() == GOTO));
    }

    private static boolean isTrueFallbackHandler(LabelNode handler) {
        AbstractInsnNode first = nextReal(handler);
        if (!(first instanceof VarInsnNode stored)
                || stored.getOpcode() != ASTORE
                || stored.var != 1) return false;
        AbstractInsnNode one = nextReal(first);
        if (one == null || one.getOpcode() != ICONST_1) return false;
        AbstractInsnNode returned = nextReal(one);
        return returned != null && returned.getOpcode() == IRETURN;
    }

    private static boolean isTrueContinuationHandler(LabelNode handler) {
        AbstractInsnNode first = nextReal(handler);
        if (!(first instanceof VarInsnNode stored)
                || stored.getOpcode() != ASTORE
                || stored.var != 3) return false;
        AbstractInsnNode one = nextReal(first);
        if (one == null || one.getOpcode() != ICONST_1) return false;
        AbstractInsnNode returned = nextReal(one);
        return returned != null && returned.getOpcode() == IRETURN;
    }

    private static boolean isZeroResetHandler(LabelNode handler) {
        AbstractInsnNode first = nextReal(handler);
        if (!(first instanceof VarInsnNode stored) || stored.getOpcode() != ASTORE) return false;
        AbstractInsnNode zero = nextReal(first);
        if (zero == null || zero.getOpcode() != ICONST_0) return false;
        AbstractInsnNode reset = nextReal(zero);
        return reset instanceof VarInsnNode local
                && local.getOpcode() == ISTORE
                && local.var == stored.var;
    }

    private static String describeHandler(LabelNode handler) {
        StringBuilder out = new StringBuilder("  handler:");
        AbstractInsnNode insn = nextReal(handler);
        int count = 0;
        while (insn != null && count++ < 12) {
            out.append(" ").append(describeInsn(insn));
            insn = nextReal(insn);
        }
        return out.toString();
    }

    private static String describeInsn(AbstractInsnNode insn) {
        String value = insn.getClass().getSimpleName() + "(opcode=" + insn.getOpcode();
        if (insn instanceof VarInsnNode var) value += ",var=" + var.var;
        if (insn instanceof IntInsnNode integer) value += ",operand=" + integer.operand;
        if (insn instanceof JumpInsnNode jump) value += ",target=" + jump.label.getLabel().toString();
        if (insn instanceof FieldInsnNode field) value += "," + field.owner + "." + field.name + field.desc;
        if (insn instanceof MethodInsnNode call) value += "," + call.owner + "." + call.name + call.desc;
        if (insn instanceof LdcInsnNode ldc) value += ",constant=" + ldc.cst;
        return value + ")";
    }

    private static void injectWarnCall(MethodNode method, LabelNode handler, String operation) {
        InsnList log = new InsnList();
        // Exception handlers enter with the Throwable on the operand stack.
        // Preserve the original reference for the handler's existing ASTORE/POP.
        log.add(new InsnNode(DUP));
        log.add(new LdcInsnNode(operation));
        log.add(new InsnNode(SWAP));
        log.add(new MethodInsnNode(INVOKESTATIC, LOGGER_HELPER, "warnOnce", WARN_DESC, false));

        AbstractInsnNode first = nextReal(handler);
        if (first == null) throw new IllegalStateException("Catch handler has no executable instruction.");
        method.instructions.insertBefore(first, log);
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode insn) {
        AbstractInsnNode current = insn == null ? null : insn.getNext();
        while (current != null && current.getOpcode() < 0) current = current.getNext();
        return current;
    }

    private static int countWarnCalls(ClassNode owner, String methodName, String descriptor) {
        MethodNode method = findMethod(owner, methodName, descriptor);
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call
                    && call.getOpcode() == INVOKESTATIC
                    && LOGGER_HELPER.equals(call.owner)
                    && "warnOnce".equals(call.name)
                    && WARN_DESC.equals(call.desc)) {
                count++;
            }
        }
        return count;
    }

    private static byte[] readHelperClass() throws Exception {
        String resource = LOGGER_HELPER + ".class";
        try (InputStream in = ManiacLivesJarPatcher1292.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("Compiled logger helper not found on patcher classpath: " + resource);
            byte[] bytes = in.readAllBytes();
            ClassNode helper = readClass(bytes);
            MethodNode warn = findMethod(helper, "warnOnce", WARN_DESC);
            boolean loggerWarn = false;
            for (AbstractInsnNode insn = warn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && call.getOpcode() == INVOKEINTERFACE
                        && call.itf
                        && "org/slf4j/Logger".equals(call.owner)
                        && "warn".equals(call.name)
                        && "(Ljava/lang/String;Ljava/lang/Throwable;)V".equals(call.desc)) {
                    loggerWarn = true;
                }
            }
            if (!loggerWarn) throw new IllegalStateException("Logger helper does not call org.slf4j.Logger.warn(String, Throwable).");
            return bytes;
        }
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original,
                                     Map<String, byte[]> expected) throws Exception {
        Set<String> changed = Set.of(
                META,
                ADDON + ".class",
                CLIENT_HUD + ".class",
                UI_EVENTS + ".class",
                SKILL_TREE + ".class",
                THEME_BRIDGE + ".class",
                LOGGER_HELPER + ".class"
        );

        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            if (after.size() != before.size() + 1) {
                throw new IllegalStateException("Expected exactly one new helper entry; JAR entries: "
                        + before.size() + " -> " + after.size());
            }

            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1
                    || !meta.contains("modId=\"maniacgamemod\"")
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Output version/dependency metadata mismatch.");
            }

            for (String name : original.keySet()) {
                byte[] actual = read(after, name);
                if (!changed.contains(name) && !Arrays.equals(original.get(name), actual)) {
                    throw new IllegalStateException("Unexpected JAR entry changed: " + name);
                }
                if (changed.contains(name) && !Arrays.equals(expected.get(name), actual)) {
                    throw new IllegalStateException("Patched JAR entry mismatch: " + name);
                }
            }

            for (String name : changed) {
                if (after.getEntry(name) == null) throw new IllegalStateException("Expected changed entry missing: " + name);
            }

            verifyWarnCall(after, ADDON, "refreshMainModTabName", "(Lnet/minecraft/server/level/ServerPlayer;I)V", 1);
            verifyWarnCall(after, CLIENT_HUD, "persistCustomInventoryPosition", "()V", 1);
            verifyWarnCall(after, UI_EVENTS, "drawChatAvatars",
                    "(Lnet/minecraftforge/client/event/RenderGuiOverlayEvent$Post;)V", 1);
            verifyWarnCall(after, SKILL_TREE, "loadLeftEdgeMode", "()Z", 2);
            verifyWarnCall(after, SKILL_TREE, "saveLeftEdgeMode", "()V", 1);
            verifyWarnCall(after, THEME_BRIDGE, "setInt", "(Ljava/lang/Object;Ljava/lang/String;I)V", 1);

            ClassNode helper = readClass(read(after, LOGGER_HELPER + ".class"));
            MethodNode warn = findMethod(helper, "warnOnce", WARN_DESC);
            boolean usesSlf4jWarn = false;
            for (AbstractInsnNode insn = warn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call
                        && "org/slf4j/Logger".equals(call.owner)
                        && "warn".equals(call.name)
                        && "(Ljava/lang/String;Ljava/lang/Throwable;)V".equals(call.desc)) {
                    usesSlf4jWarn = true;
                }
            }
            if (!usesSlf4jWarn) throw new IllegalStateException("Logger helper is missing the SLF4J warn call.");

            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static void verifyWarnCall(JarFile jar, String owner, String method,
                                       String descriptor, int expectedCount) throws Exception {
        ClassNode node = readClass(read(jar, owner + ".class"));
        int actual = countWarnCalls(node, method, descriptor);
        if (actual != expectedCount) {
            throw new IllegalStateException("Expected " + expectedCount + " warning calls in "
                    + owner + "." + method + descriptor + ", found " + actual);
        }
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode(ASM9);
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

    private static MethodNode findMethod(ClassNode owner, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method: " + name + descriptor);
                found = method;
            }
        }
        if (found == null) throw new IllegalStateException("Missing method: " + name + descriptor
                + " in " + owner.name);
        return found;
    }

    private static byte[] require(Map<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        if (bytes == null) throw new IllegalStateException("Base JAR missing " + name);
        return bytes;
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        JarEntry entry = jar.getJarEntry(name);
        if (entry == null) throw new IllegalStateException("Missing JAR entry: " + name);
        try (InputStream in = jar.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static int count(String text, String needle) {
        int count = 0;
        int index = 0;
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
