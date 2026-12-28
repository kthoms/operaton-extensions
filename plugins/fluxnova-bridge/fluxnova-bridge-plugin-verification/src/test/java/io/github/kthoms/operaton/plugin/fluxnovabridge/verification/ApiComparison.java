/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Compares the public and protected members of a hand-written bridge type with the same type of the Fluxnova 3.1.1 jars
 * the generator reads ({@code target/generator-input}, copied by the {@code generator-input} execution).
 *
 * <p>Both sides are read as class files with ASM, never loaded: the Fluxnova engine jar names types (MyBatis, Joda,
 * Jackson, ...) that are on no class path of this module, and a loaded class would resolve them. The foreign side is
 * the jar entry, the bridge side is the class file of a {@code fluxnova-bridge-plugin*} module on this module's class
 * path (a class found anywhere else is an error, so a foreign jar can never stand in for the bridge).
 *
 * <p>A member is {@code name + descriptor} (the erased signature with the return type, as a call links to it) plus
 * whether it is static; a member both sides have must also agree on its access (public or protected), on
 * {@code abstract} and {@code final}, and on its declared exceptions ({@link #modifierMismatches}). Exempt from "the bridge has it": a Fluxnova member that {@code bridge-name-map.txt} records as
 * {@code OMITTED (needs <type>)} (the type is outside the bridge's closure, so no extension can name the member).
 * Exempt from "Fluxnova has it": a constructor that takes the facade marker, a member whose name starts with
 * {@code bridge} (the convention for the bridge's own members in a foreign type), and the members of the caller's
 * pinned allowlist (the bridge infrastructure in a foreign type that follows neither convention, such as
 * {@code unwrap()} and {@code operatonOf}): infrastructure that has no Fluxnova counterpart. A member is never exempt
 * because its signature names an Operaton or a bridge type. A member that Fluxnova's type inherits is
 * Fluxnova's too (the bridge re-declares it where it cuts the hierarchy).
 */
final class ApiComparison {

    private static final String BRIDGE_PREFIX = "io/github/kthoms/operaton/plugin/fluxnovabridge/";
    private static final String FACADE_MARKER = "L" + BRIDGE_PREFIX + "core/FacadeConstruction;";
    private static final Path INPUT = Path.of("target", "generator-input");
    private static final Path NAME_MAP = Path.of("..", "bridge-name-map.txt");

    private final Set<String> omitted = new LinkedHashSet<>();
    /** The members {@link #missingInBridge} found required, whether the bridge has them or not (for the tests' pins). */
    private int requiredMembersChecked;
    /** The types {@link #missingInBridge} compared. */
    private int typesCompared;
    /** Per type named in foreign-references.txt: the members the extensions reference ({@code name+desc}, {@code FIELD n:d}). */
    private final java.util.Map<String, Set<String>> referenced = new java.util.TreeMap<>();

    private final List<JarFile> jars = new ArrayList<>();

    ApiComparison() throws IOException {
        try (Stream<Path> files = Files.list(INPUT)) {
            for (Path jar : files.filter(f -> f.getFileName().toString().startsWith("fluxnova-"))
                    .sorted()
                    .toList()) {
                jars.add(new JarFile(jar.toFile()));
            }
        }
        if (jars.isEmpty()) {
            throw new IllegalStateException("no fluxnova-*.jar in " + INPUT.toAbsolutePath());
        }
        for (String line : Files.readAllLines(Path.of("..", "foreign-references.txt"), StandardCharsets.UTF_8)) {
            String entry = line.strip();
            if (entry.isEmpty() || entry.startsWith("#")) {
                continue;
            }
            int space = entry.indexOf(' ');
            if (space > 0) {
                entry = entry.substring(0, space); // a trailing marker such as "override"
            }
            int hash = entry.indexOf('#');
            String owner = hash < 0 ? entry : entry.substring(0, hash);
            Set<String> members = referenced.computeIfAbsent(owner, k -> new TreeSet<>());
            if (hash >= 0) {
                String member = entry.substring(hash + 1);
                members.add(member);
            }
        }
        for (String line : Files.readAllLines(NAME_MAP, StandardCharsets.UTF_8)) {
            int arrow = line.indexOf(" -> OMITTED (needs ");
            if (arrow > 0 && !line.contains("needs a hand-written initializer")) {
                omitted.add(line.substring(0, arrow));
            }
        }
    }

    void close() throws IOException {
        for (JarFile jar : jars) {
            jar.close();
        }
    }

    /** Names of the bridge types the comparison covers: the lines of {@code bridge-handwritten.txt}. */
    static List<String> handwrittenTypes() throws IOException {
        return Files.readAllLines(Path.of("..", "bridge-handwritten.txt"), StandardCharsets.UTF_8).stream()
                .map(String::strip)
                .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                .toList();
    }

    /** The binary names of every top-level type under {@code package} in the source root of a bridge module. */
    static List<String> sourceTypes(Path sourceRoot, String pkg) throws IOException {
        Path dir = sourceRoot.resolve(pkg.replace('.', '/'));
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(f -> f.toString().endsWith(".java")
                            && !f.getFileName().toString().equals("package-info.java"))
                    .map(f -> sourceRoot.relativize(f).toString().replace('\\', '/'))
                    .map(f -> f.substring(0, f.length() - ".java".length()).replace('/', '.'))
                    .sorted()
                    .toList();
        }
    }

    /** The class file of the Fluxnova type in the generator-input jars, or null when no jar has it. */
    ClassNode foreign(String binaryName) throws IOException {
        String entry = binaryName.replace('.', '/') + ".class";
        for (JarFile jar : jars) {
            var e = jar.getEntry(entry);
            if (e != null) {
                try (InputStream in = jar.getInputStream(e)) {
                    return read(in.readAllBytes());
                }
            }
        }
        return null;
    }

    /** The class file of the bridge type, or null when no bridge module has it. */
    ClassNode bridge(String binaryName) throws IOException {
        String entry = binaryName.replace('.', '/') + ".class";
        Enumeration<URL> all = ApiComparison.class.getClassLoader().getResources(entry);
        List<URL> bridge = new ArrayList<>();
        List<URL> other = new ArrayList<>();
        while (all.hasMoreElements()) {
            URL url = all.nextElement();
            (url.toString().contains("/fluxnova-bridge-plugin") ? bridge : other).add(url);
        }
        if (!other.isEmpty()) {
            throw new IllegalStateException(
                    binaryName + " is also on the class path outside the bridge modules: " + other);
        }
        if (bridge.size() > 1) {
            throw new IllegalStateException(binaryName + " is in several bridge modules: " + bridge);
        }
        if (bridge.isEmpty()) {
            return null;
        }
        try (InputStream in = bridge.get(0).openStream()) {
            return read(in.readAllBytes());
        }
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
        return node;
    }

    /**
     * One public or protected member: its key {@code name+desc} (field: {@code FIELD name:desc}), its static flag, its
     * access flags and its declared exceptions (sorted internal names; empty for a field).
     */
    record Member(String key, String display, boolean isStatic, int access, List<String> exceptions) {}

    static List<Member> members(ClassNode type) {
        List<Member> out = new ArrayList<>();
        for (FieldNode f : type.fields) {
            if (visible(f.access) && (f.access & Opcodes.ACC_SYNTHETIC) == 0) {
                out.add(new Member(
                        "FIELD " + f.name + ":" + f.desc,
                        dotted(type.name) + "#" + f.name,
                        (f.access & Opcodes.ACC_STATIC) != 0,
                        f.access,
                        List.of()));
            }
        }
        for (MethodNode m : type.methods) {
            if (visible(m.access) && (m.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) == 0) {
                StringBuilder params = new StringBuilder();
                for (Type t : Type.getArgumentTypes(m.desc)) {
                    if (params.length() > 0) {
                        params.append(',');
                    }
                    params.append(t.getClassName());
                }
                out.add(new Member(
                        m.name + m.desc,
                        dotted(type.name) + "#" + m.name + "(" + params + ")",
                        (m.access & Opcodes.ACC_STATIC) != 0,
                        m.access,
                        m.exceptions == null
                                ? List.of()
                                : m.exceptions.stream().sorted().toList()));
            }
        }
        return out;
    }

    private static boolean visible(int access) {
        return (access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) != 0;
    }

    private static String dotted(String internalName) {
        return internalName.replace('/', '.');
    }

    /** The Fluxnova members of the type that the bridge type lacks (and the name map does not record as omitted). */
    List<String> missingInBridge(ClassNode foreign, ClassNode bridge) {
        Set<String> have = new TreeSet<>();
        members(bridge).forEach(m -> have.add(m.key() + "|" + m.isStatic()));
        inherited(bridge, ApiComparison.this::bridgeQuietly).forEach(m -> have.add(m.key() + "|" + m.isStatic()));
        List<String> missing = new ArrayList<>();
        typesCompared++;
        for (Member m : members(foreign)) {
            if (omitted.contains(m.display()) || !required(foreign, m)) {
                continue;
            }
            requiredMembersChecked++;
            if (!have.contains(m.key() + "|" + m.isStatic())) {
                missing.add(m.display() + (m.isStatic() ? " [static]" : ""));
            }
        }
        return missing;
    }

    /**
     * The members both the Fluxnova type and the bridge type (declared or inherited) have, by the rule of
     * {@link #missingInBridge}, that differ in access (public or protected), {@code abstract}, {@code final} or the
     * declared exceptions: a Fluxnova caller or subclass links to such a member but fails on it
     * ({@code IllegalAccessError}, {@code IncompatibleClassChangeError}, {@code VerifyError}, or a compile error for a
     * checked exception). Changes no counter.
     */
    List<String> modifierMismatches(ClassNode foreign, ClassNode bridge) {
        java.util.Map<String, Member> have = new java.util.HashMap<>();
        // the type's own declaration wins over an inherited one of the same key
        inherited(bridge, ApiComparison.this::bridgeQuietly)
                .forEach(m -> have.putIfAbsent(m.key() + "|" + m.isStatic(), m));
        members(bridge).forEach(m -> have.put(m.key() + "|" + m.isStatic(), m));
        List<String> mismatches = new ArrayList<>();
        for (Member m : members(foreign)) {
            if (omitted.contains(m.display()) || !required(foreign, m)) {
                continue;
            }
            Member b = have.get(m.key() + "|" + m.isStatic());
            if (b == null) {
                continue; // missing altogether: missingInBridge reports it
            }
            String expected = modifiers(m);
            String actual = modifiers(b);
            if (!expected.equals(actual)) {
                mismatches.add(m.display() + ": Fluxnova [" + expected + "], bridge [" + actual + "]");
            }
        }
        return mismatches;
    }

    /**
     * How the bridge type differs from the Fluxnova type in kind (class, interface, enum, annotation), {@code abstract},
     * {@code final} or visibility (a nested type's from its own InnerClasses entry). The supertypes are
     * {@link #supertypesLost}'s. Empty when they agree.
     */
    static List<String> typeMismatches(ClassNode foreign, ClassNode bridge) {
        String expected = typeModifiers(foreign);
        String actual = typeModifiers(bridge);
        return expected.equals(actual)
                ? List.of()
                : List.of(dotted(foreign.name) + ": Fluxnova [" + expected + "], bridge [" + actual + "]");
    }

    private static String typeModifiers(ClassNode type) {
        int a = type.access;
        for (org.objectweb.asm.tree.InnerClassNode inner : type.innerClasses) {
            if (inner.name.equals(type.name)) {
                a = inner.access; // a nested type's visibility, static and abstract are recorded here
            }
        }
        StringBuilder out = new StringBuilder();
        out.append(
                (a & Opcodes.ACC_PUBLIC) != 0
                        ? "public"
                        : (a & Opcodes.ACC_PROTECTED) != 0
                                ? "protected"
                                : (a & Opcodes.ACC_PRIVATE) != 0 ? "private" : "package");
        if ((a & Opcodes.ACC_ANNOTATION) != 0) {
            out.append(" annotation");
        } else if ((a & Opcodes.ACC_INTERFACE) != 0) {
            out.append(" interface");
        } else if ((a & Opcodes.ACC_ENUM) != 0) {
            out.append(" enum");
        } else {
            out.append(" class");
            if ((a & Opcodes.ACC_ABSTRACT) != 0) {
                out.append(" abstract");
            }
        }
        if ((a & Opcodes.ACC_FINAL) != 0) {
            out.append(" final");
        }
        return out.toString();
    }

    private static String modifiers(Member m) {
        int a = m.access();
        StringBuilder out = new StringBuilder((a & Opcodes.ACC_PUBLIC) != 0 ? "public" : "protected");
        if ((a & Opcodes.ACC_ABSTRACT) != 0) {
            out.append(" abstract");
        }
        if ((a & Opcodes.ACC_FINAL) != 0) {
            out.append(" final");
        }
        if (!m.exceptions().isEmpty()) {
            out.append(" throws ").append(String.join(",", m.exceptions()));
        }
        return out.toString();
    }

    int requiredMembersChecked() {
        return requiredMembersChecked;
    }

    int typesCompared() {
        return typesCompared;
    }

    /**
     * Whether the bridge type must have the Fluxnova member, by the rule the generator writes the skeletons with: a
     * member an extension references (foreign-references.txt) always; every other member only when the type itself is
     * named there (the generator's "referenced" level) and the member's signature uses only types the bridge has
     * (the JDK, the bridge's own foreign types and the standalone libraries). A hand-written type that no extension
     * names is declared with the members it needs for its subtypes and callers, no more.
     *
     * <p>A signature that names a type outside the JDK and outside the Fluxnova jars (an slf4j or Log4j logger, a JUnit
     * or Spring or MyBatis type) is not "known": such a member is required only when an extension references it
     * (for example {@code ProcessEngineExtension#LOG}, {@code ProcessEngineRule(TestWatcher)} members).
     */
    private boolean required(ClassNode foreign, Member m) {
        Set<String> refs = referenced.get(dotted(foreign.name));
        if (refs == null) {
            return false;
        }
        if (refs.contains(m.key())) {
            return true;
        }
        String desc = m.key().startsWith("FIELD ")
                ? m.key().substring(m.key().indexOf(':') + 1)
                : m.key().substring(m.key().indexOf('('));
        return usesOnlyKnownTypes(desc);
    }

    private boolean usesOnlyKnownTypes(String desc) {
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("L([^;<]+);").matcher(desc);
        while (matcher.find()) {
            String internal = matcher.group(1);
            if (internal.startsWith("java/") || internal.startsWith("javax/") || internal.startsWith("jakarta/")) {
                continue;
            }
            if (!knownType(internal)) {
                return false;
            }
        }
        return true;
    }

    private final java.util.Map<String, Boolean> known = new java.util.HashMap<>();

    private boolean knownType(String internal) {
        return known.computeIfAbsent(internal, name -> {
            try {
                try {
                    if (name.startsWith("org/finos/fluxnova/") && bridgeQuietly(name) != null) {
                        return true;
                    }
                } catch (IllegalStateException alsoOnTheClassPath) {
                    if (alsoOnTheClassPath.getMessage() == null
                            || !alsoOnTheClassPath.getMessage().contains("is also on the class path outside")) {
                        throw alsoOnTheClassPath;
                    }
                    return true; // a standalone library (typed values, spin, connect): released as is, on the class
                    // path
                }
                // a standalone library the bridge leaves on the class path as released (not the engine API itself)
                return name.startsWith("org/finos/fluxnova/") && foreignQuietly(name) != null && !isEngineJarType(name);
            } catch (RuntimeException e) {
                throw new IllegalStateException("cannot resolve " + name, e);
            }
        });
    }

    private boolean isEngineJarType(String internal) {
        String entry = internal + ".class";
        for (JarFile jar : jars) {
            if (jar.getEntry(entry) != null) {
                String file = new java.io.File(jar.getName()).getName();
                return file.equals("fluxnova-engine.jar")
                        || file.equals("fluxnova-engine-dmn.jar")
                        || file.equals("fluxnova-engine-feel-api.jar")
                        || file.equals("fluxnova-bpm-junit5.jar");
            }
        }
        return false;
    }

    /**
     * The bridge members of the type that Fluxnova lacks and that are not bridge infrastructure.
     *
     * @param allowlist the display names ({@code type#name(params)}, {@code type#field}) of the bridge infrastructure
     *     members the caller pins
     * @param admitted collects the allowlist entries this type used (so the caller can fail on a stale entry)
     */
    List<String> extraInBridge(ClassNode foreign, ClassNode bridge, Set<String> allowlist, Set<String> admitted) {
        Set<String> have = new TreeSet<>();
        members(foreign).forEach(m -> have.add(m.key() + "|" + m.isStatic()));
        // a member Fluxnova's type inherits is Fluxnova's too: the bridge re-declares it where it cuts the hierarchy
        inherited(foreign, this::foreignQuietly).forEach(m -> have.add(m.key() + "|" + m.isStatic()));
        List<String> extra = new ArrayList<>();
        for (Member m : members(bridge)) {
            if (have.contains(m.key() + "|" + m.isStatic()) || infrastructure(m)) {
                continue;
            }
            if (allowlist.contains(m.display())) {
                admitted.add(m.display());
                continue;
            }
            extra.add(m.display() + (m.isStatic() ? " [static]" : ""));
        }
        return extra;
    }

    /** The public and protected members the type inherits from the supertypes {@code lookup} can read. */
    private static List<Member> inherited(ClassNode type, java.util.function.Function<String, ClassNode> lookup) {
        List<Member> out = new ArrayList<>();
        Set<String> seen = new TreeSet<>();
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>(type.interfaces);
        if (type.superName != null) {
            queue.add(type.superName);
        }
        while (!queue.isEmpty()) {
            String name = queue.poll();
            if (!seen.add(name)) {
                continue;
            }
            ClassNode next = lookup.apply(name);
            if (next != null) {
                out.addAll(members(next));
                queue.addAll(next.interfaces);
                if (next.superName != null) {
                    queue.add(next.superName);
                }
            }
        }
        return out;
    }

    private ClassNode foreignQuietly(String internalName) {
        try {
            return foreign(dotted(internalName));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private ClassNode bridgeQuietly(String internalName) {
        if (!internalName.startsWith("org/finos/fluxnova/")) {
            return null;
        }
        try {
            return bridge(dotted(internalName));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static boolean infrastructure(Member m) {
        if (m.key().startsWith("FIELD bridge") || m.key().startsWith("bridge")) {
            return true; // the naming convention of the bridge's own members in a foreign type
        }
        // a constructor of a facade (or of a hosted object) over its Operaton counterpart
        return m.key().startsWith("<init>(") && m.key().contains(FACADE_MARKER);
    }

    /**
     * The Fluxnova supertypes (superclass and interfaces) that exist in the bridge but that the bridge type does not
     * extend or implement, directly or through its own supertypes.
     */
    List<String> supertypesLost(ClassNode foreign, ClassNode bridge) throws IOException {
        Set<String> bridgeSupers = new TreeSet<>();
        collectSupers(bridge, bridgeSupers);
        List<String> lost = new ArrayList<>();
        List<String> wanted = new ArrayList<>();
        if (foreign.superName != null) {
            wanted.add(foreign.superName);
        }
        wanted.addAll(foreign.interfaces);
        for (String s : wanted) {
            if (!s.startsWith("org/finos/fluxnova/") || bridgeSupers.contains(s)) {
                continue;
            }
            if (bridge(dotted(s)) != null) {
                lost.add(dotted(s));
            }
        }
        return lost;
    }

    private void collectSupers(ClassNode type, Set<String> out) throws IOException {
        List<String> direct = new ArrayList<>(type.interfaces);
        if (type.superName != null) {
            direct.add(type.superName);
        }
        for (String s : direct) {
            if (out.add(s) && s.startsWith("org/finos/fluxnova/")) {
                ClassNode next = bridge(dotted(s));
                if (next != null) {
                    collectSupers(next, out);
                }
            }
        }
    }
}
