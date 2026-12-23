/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * The name rules between the foreign platform and Operaton, and the record of every decision for
 * {@code bridge-name-map.txt}.
 *
 * <p>Types: {@code <foreign-prefix>.X.Y} ↔ {@code <operaton-prefix>.X.Y'}, where {@code Y'} is {@code Y} with a
 * leading foreign label ({@code Camunda}, {@code Fluxnova}, ...) replaced by {@code Operaton}, for the top-level name
 * and each nested name. Methods: the same name and erased parameter types after type mapping; else the name with
 * the label replaced (anywhere in the name, as in {@code getCamundaFormKey} → {@code getOperatonFormKey}).
 */
final class NameMap {

    static final String OPERATON_LABEL = "Operaton";
    static final String NOT_IMPLEMENTED = "NOT-IMPLEMENTED";

    private final String foreignPrefix;
    private final String label;
    private final String operatonPrefix;
    private final TreeSet<String> lines = new TreeSet<>();

    /**
     * @param foreignPrefix the foreign package prefix, dotted ({@code org.cibseven})
     * @param label the foreign type-name label ({@code Camunda})
     * @param operatonPrefix the Operaton package prefix, dotted ({@code org.operaton})
     */
    NameMap(String foreignPrefix, String label, String operatonPrefix) {
        this.foreignPrefix = foreignPrefix.replace('.', '/') + "/";
        this.label = label;
        this.operatonPrefix = operatonPrefix.replace('.', '/') + "/";
        if (label.isEmpty()) {
            throw new IllegalArgumentException("the foreign label must not be empty");
        }
    }

    String label() {
        return label;
    }

    boolean isForeign(String internalName) {
        return internalName.startsWith(foreignPrefix);
    }

    boolean isOperaton(String internalName) {
        return internalName.startsWith(operatonPrefix);
    }

    /**
     * The Operaton counterpart's internal name of a foreign class.
     *
     * @throws IllegalArgumentException if the name is not under the foreign prefix
     */
    String toOperaton(String foreignInternalName) {
        if (!isForeign(foreignInternalName)) {
            throw new IllegalArgumentException(
                    foreignInternalName + " is not under the foreign prefix " + foreignPrefix);
        }
        String rest = foreignInternalName.substring(foreignPrefix.length());
        int slash = rest.lastIndexOf('/');
        String pkg = rest.substring(0, slash + 1);
        String[] simple = rest.substring(slash + 1).split("\\$", -1);
        StringBuilder sb = new StringBuilder(operatonPrefix).append(pkg);
        for (int i = 0; i < simple.length; i++) {
            if (i > 0) {
                sb.append('$');
            }
            String s = simple[i];
            sb.append(s.startsWith(label) ? OPERATON_LABEL + s.substring(label.length()) : s);
        }
        return sb.toString();
    }

    /** The method name with the foreign label replaced by {@code Operaton}. */
    String renameMethod(String foreignName) {
        return foreignName.replace(label, OPERATON_LABEL);
    }

    /** The parameter part of a descriptor ({@code (...)}) with every foreign class mapped to its Operaton name. */
    String mapParameters(String desc) {
        String params = desc.substring(0, desc.indexOf(')') + 1);
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < params.length()) {
            char c = params.charAt(i);
            if (c == 'L') {
                int end = params.indexOf(';', i);
                String name = params.substring(i + 1, end);
                sb.append('L').append(isForeign(name) ? toOperaton(name) : name).append(';');
                i = end + 1;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static String parameters(String desc) {
        return desc.substring(0, desc.indexOf(')') + 1);
    }

    /**
     * The Operaton method a foreign method maps to: same name and mapped erased parameters, else the label-renamed
     * name. Static methods and constructors never match.
     */
    Optional<ApiModel.MethodInfo> match(ApiModel.MethodInfo foreign, Collection<ApiModel.MethodInfo> operaton) {
        String params = mapParameters(foreign.desc());
        for (String name : List.of(foreign.name(), renameMethod(foreign.name()))) {
            for (ApiModel.MethodInfo candidate : operaton) {
                if (!candidate.isStatic()
                        && !candidate.isConstructor()
                        && candidate.name().equals(name)
                        && parameters(candidate.desc()).equals(params)) {
                    return Optional.of(candidate);
                }
            }
        }
        return Optional.empty();
    }

    /** The foreign method an Operaton method is implemented by (the inverse of {@link #match}). */
    Optional<ApiModel.MethodInfo> matchReverse(ApiModel.MethodInfo operaton, Collection<ApiModel.MethodInfo> foreign) {
        String params = parameters(operaton.desc());
        List<ApiModel.MethodInfo> renamed = new ArrayList<>();
        for (ApiModel.MethodInfo candidate : foreign) {
            if (candidate.isStatic()
                    || candidate.isConstructor()
                    || !mapParameters(candidate.desc()).equals(params)) {
                continue;
            }
            if (candidate.name().equals(operaton.name())) {
                return Optional.of(candidate);
            }
            if (renameMethod(candidate.name()).equals(operaton.name())) {
                renamed.add(candidate);
            }
        }
        return renamed.stream().findFirst();
    }

    /** Records a name-map line: {@code foreign -> target}, the target being a member or {@link #NOT_IMPLEMENTED}. */
    void record(String foreign, String target) {
        lines.add(foreign + " -> " + target);
    }

    /** The recorded lines, sorted. */
    List<String> lines() {
        return List.copyOf(lines);
    }
}
