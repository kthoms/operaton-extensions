/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.TypeVariable;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** Reflected signatures of a class, comparable across class loaders. */
final class Reflect {

    private Reflect() {}

    static String signature(Class<?> c) {
        StringBuilder sb = new StringBuilder();
        sb.append(Modifier.toString(c.getModifiers())).append(' ').append(c.getName());
        sb.append(typeParameters(c.getTypeParameters()));
        sb.append(" extends ").append(c.getGenericSuperclass());
        sb.append(" implements ").append(Arrays.toString(c.getGenericInterfaces()));
        sb.append('\n');
        for (String m : methods(c)) {
            sb.append("  ").append(m).append('\n');
        }
        for (Constructor<?> k : Arrays.stream(c.getDeclaredConstructors())
                .filter(k -> !Modifier.isPrivate(k.getModifiers()))
                .sorted((a, b) -> a.toGenericString().compareTo(b.toGenericString()))
                .toList()) {
            sb.append("  ").append(k.toGenericString()).append('\n');
        }
        return sb.toString();
    }

    static List<String> methods(Class<?> c) {
        return Arrays.stream(c.getDeclaredMethods())
                .filter(m -> !m.isSynthetic() && !Modifier.isPrivate(m.getModifiers()))
                .map(Method::toGenericString)
                .sorted()
                .toList();
    }

    private static String typeParameters(TypeVariable<?>[] vars) {
        if (vars.length == 0) {
            return "";
        }
        return Arrays.stream(vars)
                .map(v -> v.getName() + " extends " + Arrays.toString(v.getBounds()))
                .collect(Collectors.joining(", ", "<", ">"));
    }
}
