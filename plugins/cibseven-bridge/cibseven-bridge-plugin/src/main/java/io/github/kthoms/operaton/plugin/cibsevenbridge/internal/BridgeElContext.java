/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.internal;

import jakarta.el.ELContext;
import jakarta.el.ELResolver;
import jakarta.el.EvaluationListener;
import jakarta.el.FunctionMapper;
import jakarta.el.ImportHandler;
import jakarta.el.VariableMapper;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The engine's EL context with its resolver wrapped in a {@link BridgeElResolver}. Every other member delegates, so
 * the resolution state, context objects (the variable scope), locale, lambda scopes and listeners are the engine
 * context's own.
 */
final class BridgeElContext extends ELContext {

    private final ELContext delegate;
    private final BridgeElResolver resolver;

    private BridgeElContext(ELContext delegate) {
        this.delegate = delegate;
        this.resolver = new BridgeElResolver(delegate.getELResolver());
    }

    static ELContext wrap(ELContext context) {
        Objects.requireNonNull(context, "context");
        return context instanceof BridgeElContext ? context : new BridgeElContext(context);
    }

    @Override
    public ELResolver getELResolver() {
        return resolver;
    }

    @Override
    public FunctionMapper getFunctionMapper() {
        return delegate.getFunctionMapper();
    }

    @Override
    public VariableMapper getVariableMapper() {
        return delegate.getVariableMapper();
    }

    @Override
    public void setPropertyResolved(boolean resolved) {
        delegate.setPropertyResolved(resolved);
    }

    @Override
    public void setPropertyResolved(Object base, Object property) {
        delegate.setPropertyResolved(base, property);
    }

    @Override
    public boolean isPropertyResolved() {
        return delegate.isPropertyResolved();
    }

    @Override
    public void putContext(Class<?> key, Object contextObject) {
        delegate.putContext(key, contextObject);
    }

    @Override
    public Object getContext(Class<?> key) {
        return delegate.getContext(key);
    }

    @Override
    public ImportHandler getImportHandler() {
        return delegate.getImportHandler();
    }

    @Override
    public Locale getLocale() {
        return delegate.getLocale();
    }

    @Override
    public void setLocale(Locale locale) {
        delegate.setLocale(locale);
    }

    @Override
    public void addEvaluationListener(EvaluationListener listener) {
        delegate.addEvaluationListener(listener);
    }

    @Override
    public List<EvaluationListener> getEvaluationListeners() {
        return delegate.getEvaluationListeners();
    }

    @Override
    public void notifyBeforeEvaluation(String expression) {
        delegate.notifyBeforeEvaluation(expression);
    }

    @Override
    public void notifyAfterEvaluation(String expression) {
        delegate.notifyAfterEvaluation(expression);
    }

    @Override
    public void notifyPropertyResolved(Object base, Object property) {
        delegate.notifyPropertyResolved(base, property);
    }

    @Override
    public boolean isLambdaArgument(String argument) {
        return delegate.isLambdaArgument(argument);
    }

    @Override
    public Object getLambdaArgument(String argument) {
        return delegate.getLambdaArgument(argument);
    }

    @Override
    public void enterLambdaScope(Map<String, Object> arguments) {
        delegate.enterLambdaScope(arguments);
    }

    @Override
    public void exitLambdaScope() {
        delegate.exitLambdaScope();
    }

    @Override
    public <T> T convertToType(Object obj, Class<T> type) {
        return delegate.convertToType(obj, type);
    }
}
