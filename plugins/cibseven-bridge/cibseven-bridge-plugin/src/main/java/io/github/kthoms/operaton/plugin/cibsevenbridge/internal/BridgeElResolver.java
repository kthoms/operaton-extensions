/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.internal;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import jakarta.el.ELContext;
import jakarta.el.ELResolver;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Objects;

/**
 * The engine's EL resolver with one addition: a method call on a bean ({@code ${guard.check(execution)}}) whose
 * public method takes CIB seven types gets its Operaton arguments as CIB seven objects. The arguments are converted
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
     * The arguments converted for the single public method of {@code base}'s class with this name and arity that
     * takes CIB seven parameter types and accepts every argument after conversion; the arguments unchanged when there
     * is none.
     */
    static Object[] foreignArguments(Object base, Object method, Object[] params) {
        if (base == null || params == null || params.length == 0 || !(method instanceof String name)) {
            return params;
        }
        Object[] match = null;
        for (Method candidate : base.getClass().getMethods()) {
            if (!candidate.getName().equals(name)
                    || candidate.getParameterCount() != params.length
                    || Modifier.isStatic(candidate.getModifiers())) {
                continue;
            }
            Object[] converted = convert(candidate.getParameterTypes(), params);
            if (converted != null) {
                if (match != null) {
                    return params; // ambiguous: left to the engine's own lookup
                }
                match = converted;
            }
        }
        return match == null ? params : match;
    }

    /** {@code null} when the method takes no CIB seven parameter an argument needs converting for, or one won't fit. */
    private static Object[] convert(Class<?>[] types, Object[] params) {
        Object[] out = params.clone();
        boolean converted = false;
        for (int i = 0; i < types.length; i++) {
            Object param = params[i];
            if (param == null || types[i].isInstance(param)) {
                continue;
            }
            if (!types[i].getName().startsWith("org.cibseven.") || !Bridge.isRegistered(types[i])) {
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
