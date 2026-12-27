/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * The class guard for the reverse adapters: every Fluxnova 7 type a callback of {@code bridge-callbacks.txt} receives
 * or returns (the generated reverse adapter converts each one with {@link Bridge}) has a mapping, or a
 * {@code NOT_YET_MAPPED} placeholder that fails naming it. An unmapped one would make the engine fail on the first call
 * of that callback (a BPMN parse listener on a deployment with an input/output mapping, say), not at registration.
 */
class CallbackTypesMappedTest {

    private static final Path CALLBACKS = Path.of("..", "bridge-callbacks.txt");

    @Test
    void everyTypeACallbackReceivesOrReturnsIsMapped() throws Exception {
        Bridge.ensureRegistered();
        List<Class<?>> callbacks = callbacks();
        assertThat(callbacks).hasSizeGreaterThanOrEqualTo(12);
        Set<String> checked = new TreeSet<>();
        Set<String> unmapped = new TreeSet<>();
        for (Class<?> callback : callbacks) {
            // the reverse adapter exists for each listed callback
            Class.forName("io.github.kthoms.operaton.plugin.fluxnovabridge.core.reverse." + callback.getSimpleName()
                    + "Reverse");
            for (Method method : callback.getMethods()) {
                if (Modifier.isStatic(method.getModifiers()) || method.getDeclaringClass() == Object.class) {
                    continue;
                }
                List<Class<?>> types = new ArrayList<>();
                for (Type parameter : method.getGenericParameterTypes()) {
                    collect(parameter, types);
                }
                collect(method.getGenericReturnType(), types);
                for (Class<?> type : types) {
                    if (!type.getName().startsWith("org.finos.fluxnova.")) {
                        continue;
                    }
                    String site = callback.getSimpleName() + "#" + method.getName() + ": " + type.getName();
                    checked.add(type.getName());
                    if (!Bridge.isServed(type) && !HandwrittenRegistrations.NOT_YET_MAPPED.contains(type)) {
                        unmapped.add(site);
                    }
                }
            }
        }
        assertThat(unmapped).as("callback types without a bridge mapping").isEmpty();
        // the table is not vacuous: Element, ActivityImpl, IoMapping, CmmnSentryDeclaration, DelegateTask, ...
        assertThat(checked).hasSizeGreaterThanOrEqualTo(30);
    }

    private static List<Class<?>> callbacks() throws IOException, ClassNotFoundException {
        List<Class<?>> callbacks = new ArrayList<>();
        for (String line : Files.readAllLines(CALLBACKS, StandardCharsets.UTF_8)) {
            String name = line.strip();
            if (!name.isEmpty() && !name.startsWith("#")) {
                callbacks.add(Class.forName(name));
            }
        }
        return callbacks;
    }

    /** The classes a (generic) type names: the raw type, type arguments, wildcard and variable bounds, components. */
    private static void collect(Type type, List<Class<?>> out) {
        if (type instanceof Class<?> c) {
            out.add(c.isArray() ? c.getComponentType() : c);
        } else if (type instanceof ParameterizedType p) {
            collect(p.getRawType(), out);
            for (Type argument : p.getActualTypeArguments()) {
                collect(argument, out);
            }
        } else if (type instanceof WildcardType w) {
            for (Type bound : w.getUpperBounds()) {
                collect(bound, out);
            }
        } else if (type instanceof TypeVariable<?> v) {
            for (Type bound : v.getBounds()) {
                collect(bound, out);
            }
        } else if (type instanceof GenericArrayType a) {
            collect(a.getGenericComponentType(), out);
        }
    }
}
