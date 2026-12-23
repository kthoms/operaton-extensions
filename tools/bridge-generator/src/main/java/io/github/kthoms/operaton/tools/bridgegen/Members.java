/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The instance methods a facade or reverse adapter has to implement: every method of a type and its supertypes, with
 * the supertypes' type variables substituted by the type arguments they are inherited with, and the conversion code
 * between the two platforms' types.
 */
final class Members {

    private static final Set<String> OBJECT_METHODS =
            Set.of("equals(Ljava/lang/Object;)", "hashCode()", "toString()", "getClass()", "clone()", "finalize()");

    private static final ClassName CLASS = ClassName.get(Class.class);

    private static final Set<ClassName> COLLECTIONS =
            Set.of(ClassName.get(List.class), ClassName.get(Set.class), ClassName.get(Map.class));

    /** A method as seen from the root type. */
    record Resolved(
            ApiModel.ClassInfo declaring,
            ApiModel.MethodInfo method,
            List<TypeVariableName> typeVariables,
            List<TypeName> parameters,
            TypeName returnType,
            List<TypeName> exceptions,
            List<String> parameterNames,
            Map<String, List<TypeName>> bounds,
            Set<String> classTypeVariables) {

        String name() {
            return method.name();
        }

        TypeName erasure(TypeName t) {
            return Members.erasure(t, bounds);
        }
    }

    private Members() {}

    /**
     * Every non-static, non-private method of {@code root} and its supertypes, the most derived declaration of each
     * {@code name(erased parameters)} first, sorted by name and parameters. {@code Object}'s methods are left out.
     *
     * @throws IllegalStateException if a supertype cannot be found in the model
     */
    static List<Resolved> collect(ApiModel model, ApiModel.ClassInfo root) {
        Map<String, List<TypeName>> rootBounds = new LinkedHashMap<>();
        for (TypeVariableName tv : model.classSignature(root).typeVariables()) {
            rootBounds.put(tv.name(), tv.bounds());
        }
        Set<String> classTypeVariables = Set.copyOf(rootBounds.keySet());
        List<Resolved> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<String> visited = new HashSet<>();
        Deque<Map.Entry<ApiModel.ClassInfo, Map<String, TypeName>>> queue = new ArrayDeque<>();
        queue.add(Map.entry(root, Map.of()));
        while (!queue.isEmpty()) {
            Map.Entry<ApiModel.ClassInfo, Map<String, TypeName>> entry = queue.poll();
            ApiModel.ClassInfo type = entry.getKey();
            Map<String, TypeName> subst = entry.getValue();
            if (!visited.add(type.name()) || type.name().equals("java/lang/Object")) {
                continue;
            }
            for (ApiModel.MethodInfo m : type.methods()) {
                if (m.isStatic() || m.isPrivate() || m.isSyntheticOrBridge() || m.name().startsWith("<")
                        || OBJECT_METHODS.contains(m.key())
                        || (!m.isPublic() && !m.isProtected() && !type.isInterface())) {
                    continue;
                }
                ApiModel.MethodSignature sig = model.methodSignature(type, m);
                Map<String, TypeName> local = new HashMap<>(subst);
                Map<String, List<TypeName>> bounds = new LinkedHashMap<>(rootBounds);
                List<TypeVariableName> typeVars = new ArrayList<>();
                for (TypeVariableName tv : sig.typeVariables()) {
                    local.remove(tv.name());
                }
                for (TypeVariableName tv : sig.typeVariables()) {
                    List<TypeName> b = new ArrayList<>();
                    for (TypeName bound : tv.bounds()) {
                        b.add(substitute(bound, local));
                    }
                    bounds.put(tv.name(), b);
                    typeVars.add(TypeVariableName.get(tv.name(), b.toArray(TypeName[]::new)));
                }
                List<TypeName> params = new ArrayList<>();
                for (TypeName p : sig.parameters()) {
                    params.add(capture(substitute(p, local)));
                }
                StringBuilder key = new StringBuilder(m.name()).append('(');
                for (TypeName p : params) {
                    key.append(erasure(p, bounds)).append(',');
                }
                if (!seen.add(key.toString())) {
                    continue;
                }
                List<TypeName> exceptions = new ArrayList<>();
                for (TypeName e : sig.exceptions()) {
                    exceptions.add(substitute(e, local));
                }
                out.add(new Resolved(
                        type,
                        m,
                        typeVars,
                        params,
                        capture(substitute(sig.returnType(), local)),
                        exceptions,
                        sig.parameterNames(),
                        bounds,
                        classTypeVariables.stream()
                                .filter(n -> sig.typeVariables().stream().noneMatch(tv -> tv.name().equals(n)))
                                .collect(java.util.stream.Collectors.toUnmodifiableSet())));
            }
            ApiModel.ClassSignature cs = model.classSignature(type);
            List<TypeName> supertypes = new ArrayList<>(cs.interfaces());
            if (cs.superclass() != null) {
                supertypes.add(cs.superclass());
            }
            for (TypeName st : supertypes) {
                ClassName raw = st instanceof ParameterizedTypeName p ? p.rawType() : (ClassName) st;
                String internal = internalName(raw);
                ApiModel.ClassInfo superInfo = model.find(internal)
                        .orElseThrow(() -> new IllegalStateException("cannot resolve supertype "
                                + raw.reflectionName() + " of " + type.binaryName() + ": class not found"));
                List<TypeVariableName> formal = model.classSignature(superInfo).typeVariables();
                Map<String, TypeName> next = new HashMap<>();
                if (st instanceof ParameterizedTypeName p) {
                    for (int i = 0; i < formal.size(); i++) {
                        next.put(formal.get(i).name(), substitute(p.typeArguments().get(i), subst));
                    }
                } else {
                    for (TypeVariableName tv : formal) {
                        next.put(tv.name(), tv.bounds().isEmpty() ? ClassName.OBJECT : erasure(tv.bounds().get(0), Map.of()));
                    }
                }
                queue.add(Map.entry(superInfo, next));
            }
        }
        out.sort(Comparator.comparing(Resolved::name).thenComparing(r -> r.method().readable()));
        return out;
    }

    static String internalName(ClassName c) {
        return c.reflectionName().replace('.', '/');
    }

    static TypeName substitute(TypeName t, Map<String, TypeName> subst) {
        if (subst.isEmpty()) {
            return t;
        }
        if (t instanceof TypeVariableName tv) {
            return subst.getOrDefault(tv.name(), tv);
        }
        if (t instanceof ParameterizedTypeName p) {
            List<TypeName> args = new ArrayList<>();
            for (TypeName a : p.typeArguments()) {
                args.add(substitute(a, subst));
            }
            if (p.enclosingType() != null) {
                ParameterizedTypeName enclosing = (ParameterizedTypeName) substitute(p.enclosingType(), subst);
                return enclosing.nestedClass(p.rawType().simpleName(), args);
            }
            return ParameterizedTypeName.get(p.rawType(), args.toArray(TypeName[]::new));
        }
        if (t instanceof WildcardTypeName w) {
            if (!w.lowerBounds().isEmpty()) {
                return WildcardTypeName.supertypeOf(substitute(w.lowerBounds().get(0), subst));
            }
            return WildcardTypeName.subtypeOf(substitute(w.upperBounds().get(0), subst));
        }
        if (t instanceof ArrayTypeName a) {
            return ArrayTypeName.of(substitute(a.componentType(), subst));
        }
        return t;
    }

    /** A wildcard substituted into a top-level position becomes its upper bound. */
    private static TypeName capture(TypeName t) {
        if (t instanceof WildcardTypeName w) {
            return w.lowerBounds().isEmpty() ? w.upperBounds().get(0) : ClassName.OBJECT;
        }
        return t;
    }

    /** The erasure: a class name, an array of erasures, or a primitive. */
    static TypeName erasure(TypeName t, Map<String, List<TypeName>> bounds) {
        if (t instanceof ParameterizedTypeName p) {
            return p.rawType();
        }
        if (t instanceof TypeVariableName tv) {
            List<TypeName> b = bounds.containsKey(tv.name()) ? bounds.get(tv.name()) : tv.bounds();
            if (b == null || b.isEmpty()) {
                return ClassName.OBJECT;
            }
            Map<String, List<TypeName>> without = new HashMap<>(bounds);
            without.remove(tv.name()); // a self-referencing bound (T extends Comparable<T>) ends here
            return erasure(b.get(0), without);
        }
        if (t instanceof ArrayTypeName a) {
            return ArrayTypeName.of(erasure(a.componentType(), bounds));
        }
        if (t instanceof WildcardTypeName w) {
            return w.lowerBounds().isEmpty() ? erasure(w.upperBounds().get(0), bounds) : ClassName.OBJECT;
        }
        return t;
    }

    /** Whether a type mentions a class of either platform, type-variable bounds included. */
    static boolean mentionsBridged(TypeName t, NameMap names, Map<String, List<TypeName>> bounds) {
        return mentions(t, names, bounds, new HashSet<>());
    }

    private static boolean mentions(TypeName t, NameMap names, Map<String, List<TypeName>> bounds, Set<String> seen) {
        if (t instanceof ClassName c) {
            String internal = internalName(c);
            return names.isForeign(internal) || names.isOperaton(internal);
        }
        if (t instanceof ParameterizedTypeName p) {
            if (mentions(p.rawType(), names, bounds, seen)) {
                return true;
            }
            for (TypeName a : p.typeArguments()) {
                if (mentions(a, names, bounds, seen)) {
                    return true;
                }
            }
            return p.enclosingType() != null && mentions(p.enclosingType(), names, bounds, seen);
        }
        if (t instanceof TypeVariableName tv) {
            if (!seen.add(tv.name())) {
                return false;
            }
            List<TypeName> b = bounds.containsKey(tv.name()) ? bounds.get(tv.name()) : tv.bounds();
            for (TypeName bound : b == null ? List.<TypeName>of() : b) {
                if (mentions(bound, names, bounds, seen)) {
                    return true;
                }
            }
            return false;
        }
        if (t instanceof WildcardTypeName w) {
            for (TypeName b : w.upperBounds()) {
                if (mentions(b, names, bounds, seen)) {
                    return true;
                }
            }
            for (TypeName b : w.lowerBounds()) {
                if (mentions(b, names, bounds, seen)) {
                    return true;
                }
            }
            return false;
        }
        if (t instanceof ArrayTypeName a) {
            return mentions(a.componentType(), names, bounds, seen);
        }
        return false;
    }

    /**
     * The expression converting {@code expr} (of a type with erasure {@code fromErasure}) to the target type, through
     * {@code Bridge.<method>}, or empty when it cannot be converted. Types of neither platform pass through when the
     * erasures are equal.
     *
     * @param fromType the static type of {@code expr}
     * @param fromBounds type-variable bounds for {@code fromType}
     * @param toType the type wanted
     * @param toBounds type-variable bounds for {@code toType}
     * @param bridgeMethod {@code toForeign} or {@code toOperaton}
     */
    static Optional<CodeBlock> convert(
            CodeBlock expr,
            Resolved fromMember,
            TypeName fromType,
            Resolved toMember,
            TypeName toType,
            NameMap names,
            ClassName bridge,
            String bridgeMethod) {
        Map<String, List<TypeName>> fromBounds = fromMember.bounds();
        Map<String, List<TypeName>> toBounds = toMember.bounds();
        TypeName fromErasure = erasure(fromType, fromBounds);
        TypeName toErasure = erasure(toType, toBounds);
        if (mentionsClass(fromType) || mentionsClass(toType)) {
            return Optional.empty(); // a class object names one platform's type: it cannot cross unchanged
        }
        boolean bridged = mentionsBridged(fromType, names, fromBounds) || mentionsBridged(toType, names, toBounds);
        if (!bridged) {
            if (mentionsTypeVariable(fromType, fromMember.classTypeVariables())
                    || mentionsTypeVariable(toType, toMember.classTypeVariables())) {
                // a class type variable of a generic facade may hold the other platform's objects at run time
                return Optional.empty();
            }
            return fromErasure.equals(toErasure) ? Optional.of(expr) : Optional.empty();
        }
        if (fromErasure.isPrimitive() || toErasure.isPrimitive() || fromErasure.equals(TypeName.VOID)) {
            return Optional.empty();
        }
        if (toErasure instanceof ClassName c) {
            String internal = internalName(c);
            if (names.isForeign(internal) || names.isOperaton(internal)) {
                return Optional.of(CodeBlock.of("$T.$L($L, $T.class)", bridge, bridgeMethod, expr, c));
            }
            if (COLLECTIONS.contains(c) && c.equals(fromErasure)) {
                return Optional.of(CodeBlock.of("$T.$L($L, $T.class)", bridge, bridgeMethod, expr, c));
            }
        }
        return Optional.empty();
    }

    private static boolean mentionsClass(TypeName t) {
        if (t instanceof ClassName c) {
            return c.equals(CLASS);
        }
        if (t instanceof ParameterizedTypeName p) {
            return p.rawType().equals(CLASS)
                    || p.typeArguments().stream().anyMatch(Members::mentionsClass)
                    || (p.enclosingType() != null && mentionsClass(p.enclosingType()));
        }
        if (t instanceof WildcardTypeName w) {
            return w.upperBounds().stream().anyMatch(Members::mentionsClass)
                    || w.lowerBounds().stream().anyMatch(Members::mentionsClass);
        }
        if (t instanceof ArrayTypeName a) {
            return mentionsClass(a.componentType());
        }
        return false;
    }

    private static boolean mentionsTypeVariable(TypeName t, Set<String> names) {
        if (names.isEmpty()) {
            return false;
        }
        if (t instanceof TypeVariableName tv) {
            return names.contains(tv.name());
        }
        if (t instanceof ParameterizedTypeName p) {
            return p.typeArguments().stream().anyMatch(a -> mentionsTypeVariable(a, names))
                    || (p.enclosingType() != null && mentionsTypeVariable(p.enclosingType(), names));
        }
        if (t instanceof WildcardTypeName w) {
            return w.upperBounds().stream().anyMatch(b -> mentionsTypeVariable(b, names))
                    || w.lowerBounds().stream().anyMatch(b -> mentionsTypeVariable(b, names));
        }
        if (t instanceof ArrayTypeName a) {
            return mentionsTypeVariable(a.componentType(), names);
        }
        return false;
    }

    /** Whether a cast to {@code type} is needed after a conversion that yields its erasure. */
    static boolean needsCast(TypeName type, TypeName erasure) {
        return !type.equals(erasure);
    }
}
