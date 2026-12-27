/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import jakarta.el.ELContext;
import jakarta.el.ELResolver;
import jakarta.el.ExpressionFactory;
import jakarta.el.MethodExpression;
import jakarta.el.MethodInfo;
import jakarta.el.MethodReference;
import jakarta.el.ValueExpression;
import jakarta.el.ValueReference;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;

/**
 * The engine's expression factory, whose expressions evaluate in a {@link BridgeElContext}: a method call on a bean
 * whose method takes Fluxnova 7 types gets Fluxnova 7 arguments ({@code ${guard.check(execution)}}).
 *
 * <p>Why not a type converter: Jakarta EL picks the method in {@code BeanELResolver.invoke} by asking the global
 * {@code ELManager} factory whether each argument is coercible, before any converter of the engine's factory is
 * consulted, so a Fluxnova 7-typed method is reported as not found. Converting the arguments ahead of the lookup keeps
 * lookup and invocation the engine's own.
 */
public final class BridgeExpressionFactory extends ExpressionFactory {

    private final ExpressionFactory delegate;

    /** @param delegate the factory the engine would use otherwise */
    public BridgeExpressionFactory(ExpressionFactory delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public ValueExpression createValueExpression(ELContext context, String expression, Class<?> expectedType) {
        return new BridgeValueExpression(delegate.createValueExpression(context, expression, expectedType));
    }

    @Override
    public ValueExpression createValueExpression(Object instance, Class<?> expectedType) {
        return delegate.createValueExpression(instance, expectedType);
    }

    @Override
    public MethodExpression createMethodExpression(
            ELContext context, String expression, Class<?> expectedReturnType, Class<?>[] expectedParamTypes) {
        return new BridgeMethodExpression(
                delegate.createMethodExpression(context, expression, expectedReturnType, expectedParamTypes));
    }

    @Override
    public <T> T coerceToType(Object obj, Class<T> targetType) {
        return delegate.coerceToType(obj, targetType);
    }

    @Override
    public ELResolver getStreamELResolver() {
        return delegate.getStreamELResolver();
    }

    @Override
    public Map<String, Method> getInitFunctionMap() {
        return delegate.getInitFunctionMap();
    }

    /** A value expression evaluated in a {@link BridgeElContext}. */
    static final class BridgeValueExpression extends ValueExpression {

        private static final long serialVersionUID = 1L;

        private final ValueExpression delegate;

        BridgeValueExpression(ValueExpression delegate) {
            this.delegate = delegate;
        }

        @Override
        public <T> T getValue(ELContext context) {
            return delegate.getValue(BridgeElContext.wrap(context));
        }

        @Override
        public void setValue(ELContext context, Object value) {
            delegate.setValue(BridgeElContext.wrap(context), value);
        }

        @Override
        public boolean isReadOnly(ELContext context) {
            return delegate.isReadOnly(BridgeElContext.wrap(context));
        }

        @Override
        public Class<?> getType(ELContext context) {
            return delegate.getType(BridgeElContext.wrap(context));
        }

        @Override
        public Class<?> getExpectedType() {
            return delegate.getExpectedType();
        }

        @Override
        public ValueReference getValueReference(ELContext context) {
            return delegate.getValueReference(BridgeElContext.wrap(context));
        }

        @Override
        public String getExpressionString() {
            return delegate.getExpressionString();
        }

        @Override
        public boolean isLiteralText() {
            return delegate.isLiteralText();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof BridgeValueExpression that && delegate.equals(that.delegate);
        }

        @Override
        public int hashCode() {
            return delegate.hashCode();
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }

    /** A method expression evaluated in a {@link BridgeElContext}. */
    static final class BridgeMethodExpression extends MethodExpression {

        private static final long serialVersionUID = 1L;

        private final MethodExpression delegate;

        BridgeMethodExpression(MethodExpression delegate) {
            this.delegate = delegate;
        }

        @Override
        public MethodInfo getMethodInfo(ELContext context) {
            return delegate.getMethodInfo(BridgeElContext.wrap(context));
        }

        @Override
        public Object invoke(ELContext context, Object[] params) {
            return delegate.invoke(BridgeElContext.wrap(context), params);
        }

        @Override
        public boolean isParametersProvided() {
            return delegate.isParametersProvided();
        }

        @Override
        public MethodReference getMethodReference(ELContext context) {
            return delegate.getMethodReference(BridgeElContext.wrap(context));
        }

        @Override
        public String getExpressionString() {
            return delegate.getExpressionString();
        }

        @Override
        public boolean isLiteralText() {
            return delegate.isLiteralText();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof BridgeMethodExpression that && delegate.equals(that.delegate);
        }

        @Override
        public int hashCode() {
            return delegate.hashCode();
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}
