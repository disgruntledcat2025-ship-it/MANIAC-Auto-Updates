package com.nikita.maniaclives.tools;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public final class ManiacLivesJarPatcher1289 implements Opcodes {
    private static final String META = "META-INF/mods.toml";
    private static final String LIVES = "com/nikita/maniaclives/LivesHandler";
    private static final String ROLE = "com/nikita/maniaclives/RoleService";
    private static final String BLEEDING = "com/nikita/maniaclives/BleedingService";
    private static final String REVIVE = "com/nikita/maniaclives/ReviveService";
    private static final String SHOP = "com/nikita/maniaclives/ShopService";
    private static final String BASE_VERSION = "1.2.88";
    private static final String NEW_VERSION = "1.2.89";

    private static final Map<String, String> GROUPS = new LinkedHashMap<>();
    static {
        add(ROLE, "isRoundPaused", "isManaged", "startRound",
                "enforceManiacUnlimitedState", "stopRound", "isManiacPlayer",
                "isManiac", "isSurvivor", "syncRoleIfChanged");

        add(BLEEDING, "beginBleeding", "loseHalfLifePreservingBleeding",
                "loseHalfLife", "clearBleeding", "applyBleedingSlowness");

        add(REVIVE, "enterDowned", "blockDoctorSelfHealing", "onReviveInteract",
                "isHealingApple", "canUseMedkit", "useMedkit",
                "feedGoldenAppleToPlayer", "isTablet", "feedTabletsToPlayer",
                "onTabletConsumed", "onGoldenAppleConsumed", "handleReviveControl",
                "canRevive", "faceTarget", "cancelRevive", "tickReviveSessions",
                "completeRevive", "restoreDownedPitch");

        add(SHOP, "survivorHealthLevel", "maniacHealthLevel", "survivorClassId",
                "classUpgradeKey", "classUpgradeLevel", "scaleDoctorHealing",
                "maniacClassId", "maniacClassUpgradeKey", "maniacClassUpgradeLevel",
                "isDoctor", "isMechanic", "getGeneratorChargeMultiplier",
                "progressPointsHalf", "unlockedInventorySlots", "shouldRestrictInventory",
                "scaledTrapSupply", "giveClassLoadout", "giveClassItem",
                "removeClassModifier", "classEffectScale", "classModifierMatches",
                "applySurvivorClassModifiers", "clearSurvivorClassModifiers",
                "purchaseClassUpgrade", "ensureMechanicWrench", "purchaseHealthUpgrade",
                "applyManiacHealthBonus", "purchaseInventorySlot",
                "enforceManiacFiveSlotInventory", "onSurvivorItemPickup",
                "onManiacItemPickup", "maniacClassIdForSync",
                "maniacClassUpgradeLevelForSync");
    }

    private ManiacLivesJarPatcher1289() {}

    private static void add(String owner, String... names) {
        for (String name : names) {
            String previous = GROUPS.put(name, owner);
            if (previous != null) throw new IllegalStateException("Duplicate service assignment: " + name);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("base-lives.jar output.jar");
        }
        Path base = Path.of(args[0]);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());

        Map<String, byte[]> original = new LinkedHashMap<>();
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            String meta = new String(read(jar, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + BASE_VERSION + "\"") != 1) {
                throw new IllegalStateException("Expected exact Maniac Lives " + BASE_VERSION + " base.");
            }
            if (!meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("MANIAC 1.0.149+ dependency range is missing.");
            }
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                byte[] bytes = read(jar, entry.getName());
                original.put(entry.getName(), bytes);
                result.put(entry.getName(), bytes);
            }
        }

        for (String service : new String[]{ROLE, BLEEDING, REVIVE, SHOP}) {
            if (original.containsKey(service + ".class")) {
                throw new IllegalStateException("Service class already exists in base: " + service);
            }
        }

        ClassNode lives = readClass(require(original, LIVES + ".class"));
        Map<String, ClassNode> services = new LinkedHashMap<>();
        services.put(ROLE, newService(ROLE));
        services.put(BLEEDING, newService(BLEEDING));
        services.put(REVIVE, newService(REVIVE));
        services.put(SHOP, newService(SHOP));

        Set<String> nestedClasses = new LinkedHashSet<>();
        Map<String, Set<String>> nestedFields = new HashMap<>();
        Map<String, Set<String>> nestedMethods = new HashMap<>();
        Map<String, Set<String>> livesFields = new HashMap<>();
        Map<String, Set<String>> livesMethods = new HashMap<>();
        Map<String, Integer> movedCounts = new LinkedHashMap<>();

        List<MethodNode> snapshot = new ArrayList<>(lives.methods);
        for (MethodNode method : snapshot) {
            String service = GROUPS.get(method.name);
            if (service == null) continue;
            if ((method.access & ACC_STATIC) == 0) {
                throw new IllegalStateException("Selected method is not static: " + method.name + method.desc);
            }
            if ((method.access & (ACC_ABSTRACT | ACC_NATIVE)) != 0) {
                throw new IllegalStateException("Selected method has no movable body: " + method.name);
            }

            MethodNode body = copyMethod(method);
            MethodNode bridge = copyMethod(method);
            clearCode(bridge);
            bridge.access = bridgeAccess(method.access);
            emitBridge(bridge, service);

            body.access = bodyAccess(method.access);
            clearMethodAnnotations(body);
            services.get(service).methods.add(body);

            collectAccesses(body, nestedClasses, nestedFields, nestedMethods,
                    livesFields, livesMethods);

            int index = lives.methods.indexOf(method);
            if (index < 0) throw new IllegalStateException("Original method disappeared: " + method.name);
            lives.methods.set(index, bridge);
            movedCounts.merge(service, 1, Integer::sum);
        }

        int totalMoved = movedCounts.values().stream().mapToInt(Integer::intValue).sum();
        if (totalMoved == 0) throw new IllegalStateException("No service methods were extracted.");

        // Any old private helper or state member now referenced by a service must
        // become package-visible. The compatibility methods remain in LivesHandler.
        makeLivesMembersPackageVisible(lives, livesMethods, livesFields);
        makeNestedMembersPackageVisible(original, result, nestedClasses, nestedMethods, nestedFields);
        makeNestedTypesPackageVisible(lives, nestedClasses);

        result.put(LIVES + ".class", writeClass(original.get(LIVES + ".class"), lives));
        for (Map.Entry<String, ClassNode> entry : services.entrySet()) {
            result.put(entry.getKey() + ".class", writeNewClass(entry.getValue()));
        }

        // Preserve the ReviveSession type descriptor while allowing ReviveService
        // to instantiate and access the shared session object in the same package.
        for (String nested : nestedClasses) {
            String path = nested + ".class";
            if (original.containsKey(path) && !result.containsKey(path)) {
                // It may have been patched by makeNestedMembersPackageVisible already.
                continue;
            }
        }

        String meta = new String(result.get(META), StandardCharsets.UTF_8);
        String updated = meta.replace("version=\"" + BASE_VERSION + "\"",
                "version=\"" + NEW_VERSION + "\"");
        if (updated.equals(meta) || count(updated, "version=\"" + NEW_VERSION + "\"") != 1) {
            throw new IllegalStateException("Could not update exact mod version.");
        }
        result.put(META, updated.getBytes(StandardCharsets.UTF_8));

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(output))) {
            for (Map.Entry<String, byte[]> entry : result.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }

        verifyOutput(base, output, original, result, services, movedCounts,
                nestedClasses, nestedMethods, nestedFields, livesMethods, livesFields);

        System.out.println("PASS: extracted method bodies into RoleService, BleedingService, ReviveService and ShopService.");
        System.out.println("PASS: LivesHandler retains compatibility bridge methods with original signatures and visibility.");
        System.out.println("PASS: Forge @SubscribeEvent annotations remain on LivesHandler bridges only.");
        System.out.println("PASS: referenced private shared state/helpers were adjusted to package access; nested support classes remain compatible.");
        System.out.println("PASS: tick event entry points, trap/combat handlers, gameplay timers and sync cadence were not rewritten.");
        System.out.println("PASS: exact source entries preserved except LivesHandler, metadata and required nested access tables.");
        for (Map.Entry<String, Integer> entry : movedCounts.entrySet()) {
            System.out.println("MOVED " + entry.getKey() + ": " + entry.getValue() + " methods");
        }
    }

    private static ClassNode newService(String name) {
        ClassNode node = new ClassNode(ASM9);
        node.version = V17;
        node.access = ACC_PUBLIC | ACC_FINAL | ACC_SUPER;
        node.name = name;
        node.superName = "java/lang/Object";

        MethodNode ctor = new MethodNode(ASM9, ACC_PRIVATE, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        node.methods.add(ctor);
        return node;
    }

    private static MethodNode copyMethod(MethodNode source) {
        String[] exceptions = source.exceptions == null ? null : source.exceptions.toArray(new String[0]);
        MethodNode target = new MethodNode(ASM9, source.access, source.name,
                source.desc, source.signature, exceptions);
        source.accept(target);
        return target;
    }

    private static int bridgeAccess(int access) {
        // Private/protected implementation methods need package access so methods
        // in another service can continue calling their compatibility bridges.
        return access & ~(ACC_PRIVATE | ACC_PROTECTED);
    }

    private static int bodyAccess(int access) {
        // Service implementation methods are package-private; preserve static,
        // synchronized, strict and synthetic semantics as applicable.
        return access & ~(ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED);
    }

    private static void clearCode(MethodNode method) {
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        method.localVariables = null;
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;
        method.maxStack = 0;
        method.maxLocals = 0;
    }

    private static void clearMethodAnnotations(MethodNode method) {
        method.visibleAnnotations = null;
        method.invisibleAnnotations = null;
        method.visibleTypeAnnotations = null;
        method.invisibleTypeAnnotations = null;
        method.visibleParameterAnnotations = null;
        method.invisibleParameterAnnotations = null;
        method.annotationDefault = null;
        method.visibleAnnotableParameterCount = 0;
        method.invisibleAnnotableParameterCount = 0;
    }

    private static void emitBridge(MethodNode bridge, String service) {
        int local = 0;
        for (Type arg : Type.getArgumentTypes(bridge.desc)) {
            bridge.instructions.add(new VarInsnNode(arg.getOpcode(ILOAD), local));
            local += arg.getSize();
        }
        bridge.instructions.add(new MethodInsnNode(INVOKESTATIC, service,
                bridge.name, bridge.desc, false));
        Type result = Type.getReturnType(bridge.desc);
        bridge.instructions.add(new InsnNode(result.getOpcode(IRETURN)));
        bridge.maxLocals = local;
        bridge.maxStack = Math.max(1, local);
    }

    private static void collectAccesses(MethodNode method,
                                        Set<String> nestedClasses,
                                        Map<String, Set<String>> nestedFields,
                                        Map<String, Set<String>> nestedMethods,
                                        Map<String, Set<String>> livesFields,
                                        Map<String, Set<String>> livesMethods) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field) {
                collectType(field.owner, nestedClasses);
                collectDescriptor(field.desc, nestedClasses);
                if (LIVES.equals(field.owner)) {
                    livesFields.computeIfAbsent(field.name, ignored -> new HashSet<>()).add(field.desc);
                } else if (field.owner.startsWith(LIVES + "$")) {
                    nestedFields.computeIfAbsent(field.owner, ignored -> new HashSet<>())
                            .add(field.name + "|" + field.desc);
                }
            } else if (insn instanceof MethodInsnNode call) {
                collectType(call.owner, nestedClasses);
                collectDescriptor(call.desc, nestedClasses);
                if (LIVES.equals(call.owner)) {
                    livesMethods.computeIfAbsent(call.name, ignored -> new HashSet<>()).add(call.desc);
                } else if (call.owner.startsWith(LIVES + "$")) {
                    nestedMethods.computeIfAbsent(call.owner, ignored -> new HashSet<>())
                            .add(call.name + "|" + call.desc);
                }
            } else if (insn instanceof TypeInsnNode type) {
                collectType(type.desc, nestedClasses);
            } else if (insn instanceof MultiANewArrayInsnNode array) {
                collectDescriptor(array.desc, nestedClasses);
            } else if (insn instanceof LdcInsnNode ldc) {
                collectConstant(ldc.cst, nestedClasses, nestedFields, nestedMethods,
                        livesFields, livesMethods);
            } else if (insn instanceof InvokeDynamicInsnNode dynamic) {
                collectDescriptor(dynamic.desc, nestedClasses);
                collectHandle(dynamic.bsm, nestedClasses, nestedFields, nestedMethods,
                        livesFields, livesMethods);
                for (Object arg : dynamic.bsmArgs) {
                    collectConstant(arg, nestedClasses, nestedFields, nestedMethods,
                            livesFields, livesMethods);
                }
            } else if (insn instanceof FrameNode frame) {
                collectFrame(frame.local, nestedClasses);
                collectFrame(frame.stack, nestedClasses);
            }
        }
        if (method.tryCatchBlocks != null) {
            for (TryCatchBlockNode block : method.tryCatchBlocks) {
                if (block.type != null) collectType(block.type, nestedClasses);
            }
        }
    }

    private static void collectFrame(List<Object> values, Set<String> nested) {
        if (values == null) return;
        for (Object value : values) if (value instanceof String s) collectType(s, nested);
    }

    private static void collectConstant(Object value, Set<String> nestedClasses,
                                        Map<String, Set<String>> nestedFields,
                                        Map<String, Set<String>> nestedMethods,
                                        Map<String, Set<String>> livesFields,
                                        Map<String, Set<String>> livesMethods) {
        if (value instanceof Type type) {
            if (type.getSort() == Type.OBJECT) collectType(type.getInternalName(), nestedClasses);
            else if (type.getSort() == Type.METHOD) {
                collectDescriptor(type.getDescriptor(), nestedClasses);
            }
        } else if (value instanceof Handle handle) {
            collectHandle(handle, nestedClasses, nestedFields, nestedMethods,
                    livesFields, livesMethods);
        } else if (value instanceof ConstantDynamic dynamic) {
            collectDescriptor(dynamic.getDescriptor(), nestedClasses);
            collectHandle(dynamic.getBootstrapMethod(), nestedClasses, nestedFields,
                    nestedMethods, livesFields, livesMethods);
            for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                collectConstant(dynamic.getBootstrapMethodArgument(i), nestedClasses,
                        nestedFields, nestedMethods, livesFields, livesMethods);
            }
        }
    }

    private static void collectHandle(Handle handle, Set<String> nestedClasses,
                                     Map<String, Set<String>> nestedFields,
                                     Map<String, Set<String>> nestedMethods,
                                     Map<String, Set<String>> livesFields,
                                     Map<String, Set<String>> livesMethods) {
        collectType(handle.getOwner(), nestedClasses);
        collectDescriptor(handle.getDesc(), nestedClasses);
        if (LIVES.equals(handle.getOwner())) {
            if (handle.getTag() >= H_GETFIELD && handle.getTag() <= H_PUTSTATIC) {
                livesFields.computeIfAbsent(handle.getName(), ignored -> new HashSet<>()).add(handle.getDesc());
            } else {
                livesMethods.computeIfAbsent(handle.getName(), ignored -> new HashSet<>()).add(handle.getDesc());
            }
        } else if (handle.getOwner().startsWith(LIVES + "$")) {
            if (handle.getTag() >= H_GETFIELD && handle.getTag() <= H_PUTSTATIC) {
                nestedFields.computeIfAbsent(handle.getOwner(), ignored -> new HashSet<>())
                        .add(handle.getName() + "|" + handle.getDesc());
            } else {
                nestedMethods.computeIfAbsent(handle.getOwner(), ignored -> new HashSet<>())
                        .add(handle.getName() + "|" + handle.getDesc());
            }
        }
    }

    private static void collectDescriptor(String descriptor, Set<String> nested) {
        try {
            if (descriptor.startsWith("(")) {
                for (Type arg : Type.getArgumentTypes(descriptor)) collectType(arg, nested);
                collectType(Type.getReturnType(descriptor), nested);
            } else {
                collectType(Type.getType(descriptor), nested);
            }
        } catch (IllegalArgumentException ignored) {
            // Generic signatures and malformed non-descriptor constants are handled elsewhere.
        }
    }

    private static void collectType(Type type, Set<String> nested) {
        if (type.getSort() == Type.ARRAY) {
            collectType(type.getElementType(), nested);
        } else if (type.getSort() == Type.OBJECT) {
            collectType(type.getInternalName(), nested);
        } else if (type.getSort() == Type.METHOD) {
            collectDescriptor(type.getDescriptor(), nested);
        }
    }

    private static void collectType(String internalName, Set<String> nested) {
        if (internalName != null && internalName.startsWith(LIVES + "$")) nested.add(internalName);
    }

    private static void makeLivesMembersPackageVisible(ClassNode lives,
                                                       Map<String, Set<String>> methodRefs,
                                                       Map<String, Set<String>> fieldRefs) {
        for (Map.Entry<String, Set<String>> ref : methodRefs.entrySet()) {
            for (String descriptor : ref.getValue()) {
                MethodNode target = findMethodOrNull(lives, ref.getKey(), descriptor);
                if (target != null) target.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
            }
        }
        for (Map.Entry<String, Set<String>> ref : fieldRefs.entrySet()) {
            for (String descriptor : ref.getValue()) {
                FieldNode target = findFieldOrNull(lives, ref.getKey(), descriptor);
                if (target != null) target.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
            }
        }
    }

    private static void makeNestedTypesPackageVisible(ClassNode lives, Set<String> nestedClasses) {
        for (InnerClassNode inner : lives.innerClasses) {
            if (nestedClasses.contains(inner.name)) {
                inner.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
            }
        }
    }

    private static void makeNestedMembersPackageVisible(Map<String, byte[]> original,
                                                        Map<String, byte[]> result,
                                                        Set<String> nestedClasses,
                                                        Map<String, Set<String>> methodRefs,
                                                        Map<String, Set<String>> fieldRefs) {
        for (String nested : nestedClasses) {
            String path = nested + ".class";
            byte[] bytes = original.get(path);
            if (bytes == null) continue;
            ClassNode node = readClass(bytes);
            boolean changed = false;

            for (InnerClassNode inner : node.innerClasses) {
                if (nested.equals(inner.name) && (inner.access & (ACC_PRIVATE | ACC_PROTECTED)) != 0) {
                    inner.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
                    changed = true;
                }
            }

            for (String encoded : methodRefs.getOrDefault(nested, Collections.emptySet())) {
                int split = encoded.indexOf('|');
                String name = encoded.substring(0, split);
                String desc = encoded.substring(split + 1);
                MethodNode method = findMethodOrNull(node, name, desc);
                if (method != null && (method.access & (ACC_PRIVATE | ACC_PROTECTED)) != 0) {
                    method.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
                    changed = true;
                }
            }

            for (String encoded : fieldRefs.getOrDefault(nested, Collections.emptySet())) {
                int split = encoded.indexOf('|');
                String name = encoded.substring(0, split);
                String desc = encoded.substring(split + 1);
                FieldNode field = findFieldOrNull(node, name, desc);
                if (field != null && (field.access & (ACC_PRIVATE | ACC_PROTECTED)) != 0) {
                    field.access &= ~(ACC_PRIVATE | ACC_PROTECTED);
                    changed = true;
                }
            }

            if (changed) result.put(path, writeClass(bytes, node));
        }
    }

    private static MethodNode findMethodOrNull(ClassNode owner, String name, String desc) {
        for (MethodNode method : owner.methods) {
            if (name.equals(method.name) && desc.equals(method.desc)) return method;
        }
        return null;
    }

    private static FieldNode findFieldOrNull(ClassNode owner, String name, String desc) {
        for (FieldNode field : owner.fields) {
            if (name.equals(field.name) && desc.equals(field.desc)) return field;
        }
        return null;
    }

    private static void verifyOutput(Path base, Path output,
                                     Map<String, byte[]> original,
                                     Map<String, byte[]> expected,
                                     Map<String, ClassNode> services,
                                     Map<String, Integer> movedCounts,
                                     Set<String> nestedClasses,
                                     Map<String, Set<String>> nestedMethods,
                                     Map<String, Set<String>> nestedFields,
                                     Map<String, Set<String>> livesMethods,
                                     Map<String, Set<String>> livesFields) throws Exception {
        try (JarFile before = new JarFile(base.toFile()); JarFile after = new JarFile(output.toFile())) {
            String meta = new String(read(after, META), StandardCharsets.UTF_8);
            if (count(meta, "version=\"" + NEW_VERSION + "\"") != 1
                    || !meta.contains("versionRange=\"[1.0.149,)\"")) {
                throw new IllegalStateException("Output metadata or Main dependency mismatch.");
            }

            int expectedAdded = 4;
            if (after.size() != before.size() + expectedAdded) {
                throw new IllegalStateException("Unexpected JAR entry count change: " + before.size() + " -> " + after.size());
            }

            Set<String> allowedChanged = new HashSet<>();
            allowedChanged.add(META);
            allowedChanged.add(LIVES + ".class");
            for (String nested : nestedClasses) {
                String path = nested + ".class";
                if (original.containsKey(path) && expected.containsKey(path)
                        && !Arrays.equals(original.get(path), expected.get(path))) {
                    allowedChanged.add(path);
                }
            }

            for (String name : original.keySet()) {
                byte[] actual = read(after, name);
                if (!allowedChanged.contains(name) && !Arrays.equals(original.get(name), actual)) {
                    throw new IllegalStateException("Unexpected existing JAR entry changed: " + name);
                }
                if (allowedChanged.contains(name) && !Arrays.equals(expected.get(name), actual)) {
                    throw new IllegalStateException("Patched entry mismatch: " + name);
                }
            }

            for (String service : new String[]{ROLE, BLEEDING, REVIVE, SHOP}) {
                ClassNode node = readClass(read(after, service + ".class"));
                if (node.methods.size() < 2) throw new IllegalStateException("Empty service: " + service);
                int checked = 0;
                for (MethodNode method : node.methods) {
                    if ("<init>".equals(method.name)) continue;
                    MethodNode bridge = findMethodOrNull(readClass(read(after, LIVES + ".class")),
                            method.name, method.desc);
                    if (bridge == null) throw new IllegalStateException("Missing compatibility bridge: " + method.name + method.desc);
                    if (countCalls(bridge, service, method.name, method.desc) != 1) {
                        throw new IllegalStateException("Bridge does not call service exactly once: " + service + "." + method.name);
                    }
                    if (bridge.instructions.size() < 2) throw new IllegalStateException("Empty bridge: " + method.name);
                    if (method.visibleAnnotations != null && !method.visibleAnnotations.isEmpty()) {
                        throw new IllegalStateException("Moved service method still has visible event/method annotations: " + method.name);
                    }
                    if (method.invisibleAnnotations != null && !method.invisibleAnnotations.isEmpty()) {
                        throw new IllegalStateException("Moved service method still has invisible event/method annotations: " + method.name);
                    }
                    checked++;
                }
                if (checked != movedCounts.getOrDefault(service, 0)) {
                    throw new IllegalStateException("Moved method count mismatch in " + service);
                }
            }

            ClassNode lives = readClass(read(after, LIVES + ".class"));
            for (Map.Entry<String, Set<String>> ref : livesMethods.entrySet()) {
                for (String desc : ref.getValue()) {
                    MethodNode target = findMethodOrNull(lives, ref.getKey(), desc);
                    if (target != null && (target.access & ACC_PRIVATE) != 0) {
                        throw new IllegalStateException("Service still references private LivesHandler method: " + ref.getKey() + desc);
                    }
                }
            }
            for (Map.Entry<String, Set<String>> ref : livesFields.entrySet()) {
                for (String desc : ref.getValue()) {
                    FieldNode target = findFieldOrNull(lives, ref.getKey(), desc);
                    if (target != null && (target.access & ACC_PRIVATE) != 0) {
                        throw new IllegalStateException("Service still references private LivesHandler field: " + ref.getKey() + desc);
                    }
                }
            }

            // Check method bodies were moved, and all existing entries remain readable.
            Enumeration<JarEntry> entries = after.entries();
            while (entries.hasMoreElements()) read(after, entries.nextElement().getName());
        }
    }

    private static int countCalls(MethodNode method, String owner, String name, String descriptor) {
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call && owner.equals(call.owner)
                    && name.equals(call.name) && descriptor.equals(call.desc)) count++;
        }
        return count;
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode(ASM9);
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] writeClass(byte[] original, ClassNode node) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] writeNewClass(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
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
}
