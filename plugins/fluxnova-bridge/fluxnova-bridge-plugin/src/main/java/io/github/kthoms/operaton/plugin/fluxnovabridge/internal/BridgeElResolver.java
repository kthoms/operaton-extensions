/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import jakarta.el.ELContext;
import jakarta.el.ELResolver;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The engine's EL resolver with one addition: a method call on a bean ({@code ${guard.check(execution)}}) whose
 * public method takes Fluxnova 7 types gets its Operaton arguments as Fluxnova 7 objects. The arguments are converted
 * before the engine's own resolver chain looks the method up, so method lookup, invocation, coercion and error
 * messages stay the engine's. A call that matches no such method is passed on unchanged.
 */
final class BridgeElResolver extends ELResolver {

    private final ELResolver delegate;

    BridgeElResolver(ELResolver delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public Object invoke(ELContext context, Object base, Object method, Class<?>[] paramTypes, Object[] params) {
        return delegate.invoke(context, base, method, paramTypes, foreignArguments(base, method, params));
    }

    /**
     * Per class: its public instance methods with at least one Fluxnova 7 parameter type, by name. Built once per
     * class (method expressions on a bean run on every evaluation).
     */
    private static final ClassValue<Map<String, List<Method>>> FOREIGN_METHODS = new ClassValue<>() {
        @Override
        protected Map<String, List<Method>> computeValue(Class<?> type) {
            Map<String, List<Method>> byName = new HashMap<>();
            for (Method method : type.getMethods()) {
                if (!Modifier.isStatic(method.getModifiers()) && hasForeignParameter(method)) {
                    byName.computeIfAbsent(method.getName(), name -> new ArrayList<>())
                            .add(method);
                }
            }
            byName.replaceAll((name, methods) -> List.copyOf(methods));
            return Map.copyOf(byName);
        }
    };

    private static boolean hasForeignParameter(Method method) {
        for (Class<?> type : method.getParameterTypes()) {
            if (isForeignType(type)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isForeignType(Class<?> type) {
        return type.getName().startsWith("org.finos.fluxnova.");
    }

    /**
     * The arguments with each one at a Fluxnova 7-typed parameter position converted to its Fluxnova 7 object, for the
     * public methods of {@code base}'s class with this name and arity that take Fluxnova 7 types; arguments at other
     * positions stay as they are, for the engine's own coercion and overload choice. When several such methods would
     * convert the arguments differently, the call is ambiguous for the bridge and the arguments stay unchanged.
     */
    static Object[] foreignArguments(Object base, Object method, Object[] params) {
        if (base == null || params == null || params.length == 0 || !(method instanceof String name)) {
            return params;
        }
        List<Method> candidates = FOREIGN_METHODS.get(base.getClass()).get(name);
        if (candidates == null) {
            return params;
        }
        Object[] match = null;
        for (Method candidate : candidates) {
            if (candidate.getParameterCount() != params.length) {
                continue;
            }
            Object[] converted = convert(candidate.getParameterTypes(), params);
            if (converted == null) {
                continue;
            }
            if (match != null && !sameElements(match, converted)) {
                return params; // ambiguous for the bridge: left to the engine's own lookup
            }
            match = converted;
        }
        return match == null ? params : match;
    }

    /**
     * The arguments converted at the Fluxnova 7-typed positions; {@code null} when no argument needed converting or one
     * at a Fluxnova 7 position cannot be converted to that type.
     */
    private static Object[] convert(Class<?>[] types, Object[] params) {
        Object[] out = params.clone();
        boolean converted = false;
        for (int i = 0; i < types.length; i++) {
            Object param = params[i];
            if (!isForeignType(types[i]) || param == null || types[i].isInstance(param)) {
                continue;
            }
            if (!Bridge.isRegistered(types[i])) {
                return null;
            }
            Object foreign = Bridge.toForeign(param, types[i]);
            if (!types[i].isInstance(foreign)) {
                return null;
            }
            out[i] = foreign;
            converted = true;
        }
        return converted ? out : null;
    }

    private static boolean sameElements(Object[] a, Object[] b) {
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    @Override
    public Object getValue(ELContext context, Object base, Object property) {
        return delegate.getValue(context, base, property);
    }

    @Override
    public Class<?> getType(ELContext context, Object base, Object property) {
        return delegate.getType(context, base, property);
    }

    @Override
    public void setValue(ELContext context, Object base, Object property, Object value) {
        delegate.setValue(context, base, property, value);
    }

    @Override
    public boolean isReadOnly(ELContext context, Object base, Object property) {
        return delegate.isReadOnly(context, base, property);
    }

    @Override
    public Class<?> getCommonPropertyType(ELContext context, Object base) {
        return delegate.getCommonPropertyType(context, base);
    }

    @Override
    public <T> T convertToType(ELContext context, Object obj, Class<T> targetType) {
        return delegate.convertToType(context, obj, targetType);
    }
}
