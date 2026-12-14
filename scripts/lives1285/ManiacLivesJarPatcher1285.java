package com.nikita.maniaclives.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1285 {
    private static final String META = "META-INF/mods.toml";
    private static final String LIVES_HANDLER = "com/nikita/maniaclives/LivesHandler";
    private static final String LIVES_HANDLER_ENTRY = LIVES_HANDLER + ".class";
    private static final String BASE_VERSION = "1.2.84";
    private static final String NEW_VERSION = "1.2.85";
    private static final String SELECT_DESC =
            "(Lnet/minecraft/server/level/ServerPlayer;I)Ljava/lang/String;";
    private static final String START_ROUND_DESC =
            "(Lnet/minecraft/server/level/ServerPlayer;)V";

    private ManiacLivesJarPatcher1285() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("base.jar output.jar");
        }

        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();

        try (JarFile source = new JarFile(base.toFile())) {
            String metadata = new String(read(source, META), StandardCharsets.UTF_8);
            if (count(metadata, "version=\"" + BASE_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact Maniac Lives " + BASE_VERSION + " base.");
            }

            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = read(source, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        byte[] originalLives = original.get(LIVES_HANDLER_ENTRY);
        if (originalLives == null) {
            throw new IllegalStateException("Base JAR is missing " + LIVES_HANDLER_ENTRY);
        }

        byte[] patchedLives = patchLivesHandler(originalLives);
        result.put(LIVES_HANDLER_ENTRY, patchedLives);

        String metadata = new String(result.get(META), StandardCharsets.UTF_8);
        result.put(META, metadata.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"").getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        try (JarFile before = new JarFile(base.toFile());
             JarFile after = new JarFile(output.toFile())) {
            String finalMeta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(finalMeta, "version=\"" + NEW_VERSION + "\"") != 1) {
                throw new IllegalStateException("Output metadata version mismatch.");
            }
            if (!java.util.Arrays.equals(patchedLives, read(after, LIVES_HANDLER_ENTRY))) {
                throw new IllegalStateException("Patched LivesHandler was not written.");
            }

            for (String name : original.keySet()) {
                if (META.equals(name) || LIVES_HANDLER_ENTRY.equals(name)) continue;
                if (!java.util.Arrays.equals(original.get(name), read(after, name))) {
                    throw new IllegalStateException("Unexpected existing JAR entry changed: " + name);
                }
            }

            if (after.size() != before.size()) {
                throw new IllegalStateException("Expected no added or removed JAR entries.");
            }

            Enumeration<JarEntry> verifyEntries = after.entries();
            while (verifyEntries.hasMoreElements()) {
                JarEntry entry = verifyEntries.nextElement();
                read(after, entry.getName());
            }
        }

        System.out.println("PASS: eliminated/downed guards run at the beginning of both class-selection methods.");
        System.out.println("PASS: class selection no longer invokes startRound.");
        System.out.println("PASS: round lifecycle outside the two selection methods is unchanged.");
        System.out.println("PASS: only LivesHandler.class and mods.toml changed; all other JAR entries are byte-for-byte identical.");
    }

    private static byte[] patchLivesHandler(byte[] original) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(original).accept(node, ClassReader.EXPAND_FRAMES);

        MethodNode survivor = findMethod(node, "selectSurvivorClass", SELECT_DESC);
        MethodNode maniac = findMethod(node, "selectManiacSpecialization", SELECT_DESC);

        GuardTemplate template = findGuardTemplate(survivor);

        patchSelectionMethod(survivor, template,
                "Нельзя выбрать класс, пока персонаж лежит.",
                "Выбывший игрок не может выбрать класс.");
        patchSelectionMethod(maniac, template,
                "Нельзя выбрать специализацию, пока персонаж лежит.",
                "Выбывший игрок не может выбрать направление.");

        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader,
                ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                try {
                    return super.getCommonSuperClass(type1, type2);
                } catch (Throwable ignored) {
                    return "java/lang/Object";
                }
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static MethodNode findMethod(ClassNode owner, String name, String descriptor) {
        MethodNode found = null;
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                if (found != null) throw new IllegalStateException("Duplicate method: " + name);
                found = method;
            }
        }
        if (found == null) throw new IllegalStateException("Missing method: " + name + descriptor);
        return found;
    }

    private static GuardTemplate findGuardTemplate(MethodNode survivor) {
        MethodInsnNode downed = null;
        MethodInsnNode data = null;
        FieldInsnNode eliminated = null;
        MethodInsnNode booleanGetter = null;

        for (AbstractInsnNode insn = survivor.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call) {
                if (LIVES_HANDLER.equals(call.owner) && "downed".equals(call.name)
                        && call.getOpcode() == Opcodes.INVOKESTATIC) {
                    downed = call;
                } else if (LIVES_HANDLER.equals(call.owner) && "data".equals(call.name)
                        && call.getOpcode() == Opcodes.INVOKESTATIC && data == null) {
                    data = call;
                } else if (eliminated != null
                        && "(Ljava/lang/String;)Z".equals(call.desc)
                        && call.getOpcode() == Opcodes.INVOKEVIRTUAL) {
                    booleanGetter = call;
                    break;
                }
            }
            if (insn instanceof FieldInsnNode field
                    && LIVES_HANDLER.equals(field.owner)
                    && "ELIMINATED".equals(field.name)
                    && field.getOpcode() == Opcodes.GETSTATIC) {
                eliminated = field;
            }
        }

        if (downed == null || data == null || eliminated == null || booleanGetter == null) {
            throw new IllegalStateException("Could not derive existing downed/ELIMINATED state accessors from selectSurvivorClass.");
        }
        if (!"Ljava/lang/String;".equals(eliminated.desc)) {
            throw new IllegalStateException("ELIMINATED field is not a String key.");
        }

        return new GuardTemplate(downed, data, eliminated, booleanGetter);
    }

    private static void patchSelectionMethod(MethodNode method, GuardTemplate template,
                                             String downedMessage, String eliminatedMessage) {
        removeStartRoundCall(method);
        injectStateGuards(method, template, downedMessage, eliminatedMessage);

        if (countCalls(method, "startRound", START_ROUND_DESC) != 0) {
            throw new IllegalStateException(method.name + " still invokes startRound.");
        }
        if (countCalls(method, "downed", template.downed.desc) < 1) {
            throw new IllegalStateException(method.name + " is missing its early downed check.");
        }
        if (countFieldReads(method, "ELIMINATED") < 1) {
            throw new IllegalStateException(method.name + " is missing its early ELIMINATED check.");
        }
        if (indexOfFirstCall(method, "downed") > indexOfFieldRead(method, "ELIMINATED")) {
            throw new IllegalStateException(method.name + " checks ELIMINATED before downed unexpectedly.");
        }
    }

    private static void removeStartRoundCall(MethodNode method) {
        int removed = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; ) {
            AbstractInsnNode next = insn.getNext();
            if (insn instanceof MethodInsnNode call
                    && LIVES_HANDLER.equals(call.owner)
                    && "startRound".equals(call.name)
                    && START_ROUND_DESC.equals(call.desc)) {
                AbstractInsnNode argument = previousOpcodeInsn(call);
                if (!(argument instanceof VarInsnNode var)
                        || var.getOpcode() != Opcodes.ALOAD || var.var != 0) {
                    throw new IllegalStateException("Unexpected startRound argument sequence in " + method.name);
                }
                method.instructions.remove(argument);
                method.instructions.remove(call);
                removed++;
            }
            insn = next;
        }
        if (removed != 1) {
            throw new IllegalStateException(method.name + ": expected exactly one startRound call, removed " + removed);
        }
    }

    private static AbstractInsnNode previousOpcodeInsn(AbstractInsnNode from) {
        AbstractInsnNode current = from.getPrevious();
        while (current != null && current.getOpcode() < 0) current = current.getPrevious();
        return current;
    }

    private static void injectStateGuards(MethodNode method, GuardTemplate template,
                                          String downedMessage, String eliminatedMessage) {
        LabelNode hasPlayer = new LabelNode();
        LabelNode notDowned = new LabelNode();
        LabelNode notEliminated = new LabelNode();

        InsnList guard = new InsnList();

        // The two server handlers return a String, so null and denied states
        // are rejected before role tags, class data, or round state can change.
        guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
        guard.add(new JumpInsnNode(Opcodes.IFNONNULL, hasPlayer));
        guard.add(new LdcInsnNode("Игрок не найден."));
        guard.add(new InsnNode(Opcodes.ARETURN));
        guard.add(hasPlayer);

        guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
        guard.add(new MethodInsnNode(template.downed.getOpcode(), template.downed.owner,
                template.downed.name, template.downed.desc, template.downed.itf));
        guard.add(new JumpInsnNode(Opcodes.IFEQ, notDowned));
        guard.add(new LdcInsnNode(downedMessage));
        guard.add(new InsnNode(Opcodes.ARETURN));
        guard.add(notDowned);

        guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
        guard.add(new MethodInsnNode(template.data.getOpcode(), template.data.owner,
                template.data.name, template.data.desc, template.data.itf));
        guard.add(new FieldInsnNode(template.eliminated.getOpcode(), template.eliminated.owner,
                template.eliminated.name, template.eliminated.desc));
        guard.add(new MethodInsnNode(template.booleanGetter.getOpcode(), template.booleanGetter.owner,
                template.booleanGetter.name, template.booleanGetter.desc, template.booleanGetter.itf));
        guard.add(new JumpInsnNode(Opcodes.IFEQ, notEliminated));
        guard.add(new LdcInsnNode(eliminatedMessage));
        guard.add(new InsnNode(Opcodes.ARETURN));
        guard.add(notEliminated);

        method.instructions.insert(guard);
    }

    private static int countCalls(MethodNode method, String name, String descriptor) {
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call && name.equals(call.name)
                    && descriptor.equals(call.desc)) count++;
        }
        return count;
    }

    private static int countFieldReads(MethodNode method, String name) {
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field && name.equals(field.name)
                    && field.getOpcode() == Opcodes.GETSTATIC) count++;
        }
        return count;
    }

    private static int indexOfFirstCall(MethodNode method, String name) {
        int index = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext(), index++) {
            if (insn instanceof MethodInsnNode call && name.equals(call.name)) return index;
        }
        return Integer.MAX_VALUE;
    }

    private static int indexOfFieldRead(MethodNode method, String name) {
        int index = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext(), index++) {
            if (insn instanceof FieldInsnNode field && name.equals(field.name)
                    && field.getOpcode() == Opcodes.GETSTATIC) return index;
        }
        return Integer.MAX_VALUE;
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

    private static final class GuardTemplate {
        private final MethodInsnNode downed;
        private final MethodInsnNode data;
        private final FieldInsnNode eliminated;
        private final MethodInsnNode booleanGetter;

        private GuardTemplate(MethodInsnNode downed, MethodInsnNode data,
                              FieldInsnNode eliminated, MethodInsnNode booleanGetter) {
            this.downed = downed;
            this.data = data;
            this.eliminated = eliminated;
            this.booleanGetter = booleanGetter;
        }
    }
}
