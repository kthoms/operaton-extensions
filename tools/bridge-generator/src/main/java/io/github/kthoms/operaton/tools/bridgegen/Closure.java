/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Which foreign types besides the generated API the bridge must declare, and how much of each.
 *
 * <p>A foreign type that is not generated (a {@code --handwritten} type, or a type the generated API or the extensions
 * name) is written as a skeleton at one of three levels:
 *
 * <ul>
 *   <li>{@link Level#FULL}: a supertype of a generated type (a facade implements every member it has): every
 *       public and protected member;
 *   <li>{@link Level#REFERENCED}: named in the references file: the referenced members, plus every other public and
 *       protected member whose signature uses only allowed types; the others are omitted and recorded;
 *   <li>{@link Level#DECLARATION}: only named by a signature: the declaration alone, no members.
 * </ul>
 *
 * <p>Allowed types are the JDK, Operaton, the {@code --library} jars, the generated types and the skeletons this
 * closure declares. The closure grows only through required edges: the supertypes and member types of a full type,
 * the member types of referenced members, the types on the way from a referenced member's owner to its declaring
 * type, and type parameter bounds. A required type that is not a foreign class of the {@code --foreign} jars (a
 * missing class, a third-party class, a shaded class) is an error naming the type and what needs it.
 */
final class Closure {

    enum Level {
        DECLARATION,
        REFERENCED,
        FULL
    }

    /**
     * The parsed references file: types, and members by owner ({@code name+descriptor}, {@code FIELD name:desc}); and
     * the lines skipped by {@code --ignore-references}, counted per owner (binary name), so they are reported.
     */
    record References(Set<String> types, Map<String, Set<String>> members, Map<String, Integer> ignored) {
        static References empty() {
            return new References(Set.of(), Map.of(), Map.of());
        }

        /**
         * Reads {@code owner} and {@code owner#member} lines (binary names, as {@code scan.py} prints them, a field as
         * {@code owner#FIELD name:desc}); a trailing marker (such as {@code override}) and {@code #} comment lines are
         * ignored; a line whose type or owner is in a package, or is a class (or an inner class of a class),
         * matching one of {@code ignored} (or is exactly one of its {@code owner#member} entries) is skipped and
         * counted in {@link #ignored()}.
         */
        static References read(Path file, List<java.util.regex.Pattern> ignored) {
            Set<String> types = new TreeSet<>();
            Map<String, Set<String>> members = new TreeMap<>();
            Map<String, Integer> skipped = new TreeMap<>();
            List<String> lines;
            try {
                lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot read --references " + file, e);
            }
            for (String raw : lines) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] tokens = line.split(" +");
                String entry = tokens[0];
                if (entry.endsWith("#FIELD") && tokens.length > 1) {
                    entry = entry + " " + tokens[1];
                }
                int hash = entry.indexOf('#');
                String owner = (hash < 0 ? entry : entry.substring(0, hash)).replace('.', '/');
                int slash = owner.lastIndexOf('/');
                String pkg = (slash < 0 ? "" : owner.substring(0, slash).replace('/', '.')) + ".";
                String key = entry;
                String cls = owner.replace('/', '.') + ".";
                int dollar = owner.indexOf('$');
                // a class glob also takes the inner classes (Outer$Inner) of the class it names
                String outer = dollar < 0 ? cls : owner.substring(0, dollar).replace('/', '.') + ".";
                if (ignored.stream()
                        .anyMatch(p -> p.matcher(pkg).matches()
                                || p.matcher(cls).matches()
                                || p.matcher(outer).matches()
                                || p.matcher(key).matches())) {
                    skipped.merge(owner.replace('/', '.'), 1, Integer::sum);
                    continue;
                }
                types.add(owner);
                if (hash >= 0) {
                    members.computeIfAbsent(owner, k -> new TreeSet<>()).add(entry.substring(hash + 1));
                }
            }
            return new References(types, members, skipped);
        }
    }

    private final ApiModel model;
    private final NameMap names;
    private final Set<String> generated;
    private final Set<Path> libraries;
    private final Map<String, Level> levels = new TreeMap<>();
    private final Map<String, String> reasons = new TreeMap<>();
    /** Skeleton type -> its required member keys ({@code name+desc} or {@code FIELD name:desc}). */
    private final Map<String, Set<String>> required = new TreeMap<>();

    private final Set<String> errors = new TreeSet<>();
    private final Deque<String> queue = new ArrayDeque<>();

    /**
     * @param generated internal names of every generated foreign type (top-level and nested)
     * @param skeletons internal names of the {@code --handwritten} top-level types
     */
    Closure(
            ApiModel model,
            NameMap names,
            Set<String> generated,
            Set<String> skeletons,
            Collection<Path> libraries,
            References references) {
        this.model = model;
        this.names = names;
        this.generated = generated;
        this.libraries = Set.copyOf(
                libraries.stream().map(p -> p.toAbsolutePath().normalize()).toList());
        for (String g : new TreeSet<>(generated)) {
            seedGenerated(model.require(g));
        }
        for (String h : skeletons) {
            need(h, Level.DECLARATION, "listed in --handwritten");
        }
        for (String type : references.types()) {
            need(type, Level.REFERENCED, "referenced by the extensions");
        }
        references.members().forEach((owner, members) -> members.forEach(m -> seedMember(owner, m)));
        drain();
        // a kept parameterized supertype's type arguments must stay within its type parameters' bounds: keep the
        // way from each argument up to each bound; repeat, as that can keep further supertypes
        while (keepBoundPaths()) {
            drain();
        }
    }

    /** Adds the types between a kept supertype's type arguments and its parameters' bounds; whether any was new. */
    private boolean keepBoundPaths() {
        int before = levels.size();
        for (String n : List.copyOf(levels.keySet())) {
            ApiModel.ClassInfo c = model.require(n);
            for (TypeName st : supertypesOf(c)) {
                if (!(st instanceof ParameterizedTypeName p)
                        || (levels.get(n) != Level.FULL && firstDisallowed(st).isPresent())) {
                    continue;
                }
                Optional<ApiModel.ClassInfo> raw = model.find(Members.internalName(p.rawType()));
                if (raw.isEmpty()) {
                    continue;
                }
                List<TypeVariableName> formal = model.classSignature(raw.get()).typeVariables();
                for (int i = 0; i < formal.size() && i < p.typeArguments().size(); i++) {
                    TypeName arg = p.typeArguments().get(i);
                    ClassName argRaw = arg instanceof ParameterizedTypeName ap
                            ? ap.rawType()
                            : arg instanceof ClassName cn ? cn : null;
                    if (argRaw == null) {
                        continue;
                    }
                    for (TypeName bound : formal.get(i).bounds()) {
                        ClassName boundRaw = bound instanceof ParameterizedTypeName bp
                                ? bp.rawType()
                                : bound instanceof ClassName bc ? bc : null;
                        if (boundRaw != null) {
                            keepPath(
                                    Members.internalName(argRaw),
                                    Members.internalName(boundRaw),
                                    "type argument of " + c.binaryName() + "'s supertype "
                                            + p.rawType().reflectionName());
                        }
                    }
                }
            }
        }
        return levels.size() != before || !queue.isEmpty();
    }

    /** Keeps every type and supertype edge on the way from {@code from} up to {@code to}. */
    private void keepPath(String from, String to, String why) {
        Optional<ApiModel.ClassInfo> start = model.find(from);
        if (start.isEmpty() || from.equals(to)) {
            return;
        }
        List<ApiModel.ClassInfo> path = new ArrayList<>();
        if (!pathTo(start.get(), to, path, new TreeSet<>())) {
            return;
        }
        for (int i = 0; i < path.size() - 1; i++) {
            ApiModel.ClassInfo sub = path.get(i);
            need(sub.name(), Level.DECLARATION, why);
            for (TypeName st : supertypesOf(sub)) {
                ClassName raw = st instanceof ParameterizedTypeName p ? p.rawType() : (ClassName) st;
                if (Members.internalName(raw).equals(path.get(i + 1).name())) {
                    needSupertype(st, Level.DECLARATION, sub);
                }
            }
        }
    }

    private boolean pathTo(ApiModel.ClassInfo c, String to, List<ApiModel.ClassInfo> path, Set<String> visited) {
        if (!visited.add(c.name())) {
            return false;
        }
        path.add(c);
        if (c.name().equals(to)) {
            return true;
        }
        List<String> supers = new ArrayList<>();
        if (c.superName() != null) {
            supers.add(c.superName());
        }
        supers.addAll(c.interfaces());
        for (String s : supers) {
            Optional<ApiModel.ClassInfo> sup = model.find(s);
            if (sup.isPresent() && pathTo(sup.get(), to, path, visited)) {
                return true;
            }
        }
        path.remove(path.size() - 1);
        return false;
    }

    List<String> errors() {
        return List.copyOf(errors);
    }

    /** Every skeleton type (top-level and nested) with its level. */
    Map<String, Level> levels() {
        return levels;
    }

    Optional<Level> level(String internalName) {
        return Optional.ofNullable(levels.get(internalName));
    }

    Set<String> requiredMembers(String internalName) {
        return required.getOrDefault(internalName, Set.of());
    }

    String reason(String internalName) {
        return reasons.get(internalName);
    }

    /** Whether a class may appear in a skeleton's signature. */
    boolean allowed(String internalName) {
        return levels.containsKey(internalName) || availableAsIs(internalName);
    }

    /** Whether every class a type names is allowed; returns the first one that is not. */
    Optional<String> firstDisallowed(TypeName type) {
        Set<String> classes = new TreeSet<>();
        classNames(type, classes);
        return classes.stream().filter(c -> !allowed(c)).findFirst();
    }

    Optional<String> firstDisallowed(List<TypeName> types) {
        return types.stream()
                .map(this::firstDisallowed)
                .flatMap(Optional::stream)
                .findFirst();
    }

    /** JDK, Operaton, a library class or a generated type: present without a skeleton. */
    private boolean availableAsIs(String n) {
        if (names.isOperaton(n) || generated.contains(n)) {
            return true;
        }
        if (model.find(n).isEmpty()) {
            return false;
        }
        Optional<Path> origin = model.origin(n);
        return origin.isEmpty()
                || libraries.contains(origin.get().toAbsolutePath().normalize());
    }

    private void need(String n, Level min, String why) {
        if (availableAsIs(n)) {
            return;
        }
        String binary = n.replace('/', '.');
        if (!names.isForeign(n)) {
            errors.add(binary + " (needed: " + why + ") is not a foreign class and not on the bridge class path:"
                    + " add its jar with --library, or keep the member that needs it out of the skeleton");
            return;
        }
        Optional<ApiModel.ClassInfo> info = model.find(n);
        if (info.isEmpty()) {
            errors.add(binary + " (needed: " + why + ") is not in the --foreign or --library jars");
            return;
        }
        Level old = levels.get(n);
        if (old == null) {
            reasons.put(n, why);
        }
        if (old == null || old.compareTo(min) < 0) {
            levels.put(n, min);
            queue.add(n);
        }
        if (info.get().isMember()) {
            need(info.get().outerName(), Level.DECLARATION, "encloses " + binary);
        }
    }

    private void needTypes(TypeName t, String why) {
        Set<String> classes = new TreeSet<>();
        classNames(t, classes);
        for (String c : classes) {
            need(c, Level.DECLARATION, why);
        }
    }

    private void drain() {
        while (!queue.isEmpty()) {
            String n = queue.poll();
            ApiModel.ClassInfo c = model.require(n);
            Level level = levels.get(n);
            ApiModel.ClassSignature cs = model.classSignature(c);
            for (TypeVariableName tv : cs.typeVariables()) {
                tv.bounds().forEach(b -> needTypes(b, "type parameter bound of " + c.binaryName()));
            }
            if (level == Level.FULL) {
                List<TypeName> supertypes = new ArrayList<>(cs.interfaces());
                if (cs.superclass() != null) {
                    supertypes.add(cs.superclass());
                }
                for (TypeName st : supertypes) {
                    needSupertype(st, Level.FULL, c);
                }
                for (ApiModel.MethodInfo m : c.methods()) {
                    if (visibleMember(c, m)) {
                        needSignature(c, m);
                    }
                }
                for (ApiModel.FieldInfo f : c.fields()) {
                    if (visibleField(c, f)) {
                        needTypes(model.fieldType(f), c.binaryName() + "#" + f.name());
                    }
                }
            }
            for (String key : required.getOrDefault(n, Set.of())) {
                if (key.startsWith("FIELD ")) {
                    findField(c, key).ifPresent(f -> needTypes(model.fieldType(f), c.binaryName() + "#" + f.name()));
                } else {
                    findMethod(c, key).ifPresent(m -> needSignature(c, m));
                }
            }
        }
    }

    private void needSupertype(TypeName st, Level level, ApiModel.ClassInfo of) {
        String why = "supertype of " + of.binaryName();
        ClassName raw = st instanceof ParameterizedTypeName p ? p.rawType() : (ClassName) st;
        need(Members.internalName(raw), level, why);
        if (st instanceof ParameterizedTypeName p) {
            p.typeArguments().forEach(a -> needTypes(a, why));
        }
    }

    private void needSignature(ApiModel.ClassInfo c, ApiModel.MethodInfo m) {
        ApiModel.MethodSignature sig = model.methodSignature(c, m);
        String why = c.binaryName() + "#" + m.readable();
        sig.typeVariables().forEach(tv -> tv.bounds().forEach(b -> needTypes(b, why)));
        sig.parameters().forEach(p -> needTypes(p, why));
        needTypes(sig.returnType(), why);
        sig.exceptions().forEach(e -> needTypes(e, why));
    }

    /** The supertypes and member types of a generated declaration. */
    private void seedGenerated(ApiModel.ClassInfo c) {
        ApiModel.ClassSignature cs = model.classSignature(c);
        for (TypeVariableName tv : cs.typeVariables()) {
            tv.bounds().forEach(b -> needTypes(b, "type parameter bound of " + c.binaryName()));
        }
        List<TypeName> supertypes = new ArrayList<>(cs.interfaces());
        if (cs.superclass() != null) {
            supertypes.add(cs.superclass());
        }
        for (TypeName st : supertypes) {
            needSupertype(st, Level.FULL, c);
        }
        for (ApiModel.MethodInfo m : c.methods()) {
            if (!m.isPrivate() && !m.isSyntheticOrBridge() && !m.name().equals("<clinit>")) {
                needSignature(c, m);
            }
        }
        for (ApiModel.FieldInfo f : c.fields()) {
            if (!f.isSynthetic() && (f.access() & org.objectweb.asm.Opcodes.ACC_PRIVATE) == 0) {
                needTypes(model.fieldType(f), c.binaryName() + "#" + f.name());
            }
        }
    }

    /** A referenced member: found from its owner up, required on its declaring type, the way there kept. */
    private void seedMember(String owner, String key) {
        String member = owner.replace('/', '.') + "#" + key;
        if (availableAsIs(owner) && !generated.contains(owner)) {
            return; // JDK, Operaton or a library: present as released
        }
        Optional<ApiModel.ClassInfo> start = model.find(owner);
        if (start.isEmpty()) {
            errors.add("referenced member " + member + ": " + owner.replace('/', '.')
                    + " is not in the --foreign or --library jars");
            return;
        }
        List<ApiModel.ClassInfo> path = new ArrayList<>();
        Optional<ApiModel.ClassInfo> declaring;
        try {
            declaring = declaring(start.get(), key, path, new TreeSet<>());
        } catch (IllegalStateException e) {
            errors.add("referenced member " + member + ": " + e.getMessage());
            return;
        }
        if (declaring.isEmpty()) {
            errors.add("referenced member " + member + " does not exist in the foreign jars (an API difference)");
            return;
        }
        ApiModel.ClassInfo d = declaring.get();
        // the types between the owner and the declaring type must stay supertypes, or the reference does not link
        for (int i = 0; i < path.size() - 1; i++) {
            ApiModel.ClassInfo sub = path.get(i);
            ApiModel.ClassInfo sup = path.get(i + 1);
            need(sub.name(), Level.DECLARATION, "on the way to " + member);
            for (TypeName st : supertypesOf(sub)) {
                ClassName raw = st instanceof ParameterizedTypeName p ? p.rawType() : (ClassName) st;
                if (Members.internalName(raw).equals(sup.name())) {
                    needSupertype(st, Level.DECLARATION, sub);
                }
            }
        }
        if (availableAsIs(d.name())) {
            return; // declared by a generated type, the JDK or a library
        }
        need(d.name(), Level.REFERENCED, "declares referenced " + member);
        if (required.computeIfAbsent(d.name(), k -> new TreeSet<>()).add(key) && levels.containsKey(d.name())) {
            queue.add(d.name());
        }
    }

    private List<TypeName> supertypesOf(ApiModel.ClassInfo c) {
        ApiModel.ClassSignature cs = model.classSignature(c);
        List<TypeName> out = new ArrayList<>();
        if (cs.superclass() != null) {
            out.add(cs.superclass());
        }
        out.addAll(cs.interfaces());
        return out;
    }

    /** Depth-first from {@code c} through superclasses, then interfaces; {@code path} ends at the declaring type. */
    private Optional<ApiModel.ClassInfo> declaring(
            ApiModel.ClassInfo c, String key, List<ApiModel.ClassInfo> path, Set<String> visited) {
        if (!visited.add(c.name())) {
            return Optional.empty();
        }
        path.add(c);
        boolean declares = key.startsWith("FIELD ")
                ? findField(c, key).isPresent()
                : findMethod(c, key).isPresent();
        if (declares) {
            return Optional.of(c);
        }
        List<String> supers = new ArrayList<>();
        if (c.superName() != null) {
            supers.add(c.superName());
        }
        supers.addAll(c.interfaces());
        for (String s : supers) {
            ApiModel.ClassInfo sup = model.find(s)
                    .orElseThrow(() -> new IllegalStateException("cannot resolve the hierarchy of " + c.binaryName()
                            + ": " + s.replace('/', '.') + " not found"));
            Optional<ApiModel.ClassInfo> found = declaring(sup, key, path, visited);
            if (found.isPresent()) {
                return found;
            }
        }
        path.remove(path.size() - 1);
        return Optional.empty();
    }

    static Optional<ApiModel.MethodInfo> findMethod(ApiModel.ClassInfo c, String key) {
        return c.methods().stream()
                .filter(m -> (m.name() + m.desc()).equals(key))
                .findFirst();
    }

    static Optional<ApiModel.FieldInfo> findField(ApiModel.ClassInfo c, String key) {
        String nameAndDesc = key.substring("FIELD ".length());
        return c.fields().stream()
                .filter(f -> (f.name() + ":" + f.desc()).equals(nameAndDesc))
                .findFirst();
    }

    static String methodKey(ApiModel.MethodInfo m) {
        return m.name() + m.desc();
    }

    static String fieldKey(ApiModel.FieldInfo f) {
        return "FIELD " + f.name() + ":" + f.desc();
    }

    /** A member a full skeleton declares: public or protected, or a non-private constructor. */
    static boolean visibleMember(ApiModel.ClassInfo c, ApiModel.MethodInfo m) {
        if (m.isSyntheticOrBridge() || m.name().equals("<clinit>")) {
            return false;
        }
        if (m.isConstructor()) {
            return !m.isPrivate();
        }
        return m.isPublic() || m.isProtected() || (c.isInterface() && !m.isPrivate());
    }

    static boolean visibleField(ApiModel.ClassInfo c, ApiModel.FieldInfo f) {
        return !f.isSynthetic()
                && ((f.access() & (org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_PROTECTED)) != 0
                        || c.isInterface());
    }

    /** The internal names of every class a type names (type arguments, bounds and array components included). */
    static void classNames(TypeName t, Set<String> out) {
        if (t instanceof ClassName c) {
            if (!c.isPrimitive() && !c.equals(TypeName.VOID)) {
                out.add(Members.internalName(c));
            }
        } else if (t instanceof ParameterizedTypeName p) {
            classNames(p.rawType(), out);
            p.typeArguments().forEach(a -> classNames(a, out));
            if (p.enclosingType() != null) {
                classNames(p.enclosingType(), out);
            }
        } else if (t instanceof WildcardTypeName w) {
            w.upperBounds().forEach(b -> classNames(b, out));
            w.lowerBounds().forEach(b -> classNames(b, out));
        } else if (t instanceof ArrayTypeName a) {
            classNames(a.componentType(), out);
        } else if (t instanceof TypeVariableName tv) {
            tv.bounds().forEach(b -> classNames(b, out));
        }
    }
}
