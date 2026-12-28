// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.spring;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager;
import org.springframework.context.ApplicationContext;

/**
 * Fluxnova 7's expression manager over a Spring application context. An instance wraps Operaton's
 * {@code SpringExpressionManager} over the same context and beans (so building one fails like Operaton's does when
 * the context is missing) and is an {@link Adapter} over it: handed to
 * {@code ProcessEngineConfigurationImpl#setExpressionManager} it becomes the engine's expression manager, evaluating
 * expressions against the Spring beans of the context. Fluxnova 7's is a {@code JuelExpressionManager}, a type the
 * bridge does not declare, so the class implements {@link ExpressionManager} only (the bridge's declaration has
 * {@code addFunction}; {@code createExpression} returns a type the bridge does not declare). {@code addFunction}
 * registers the function with Operaton's manager.
 */
public class SpringExpressionManager
        implements ExpressionManager, Adapter<org.operaton.bpm.engine.spring.SpringExpressionManager> {

    protected ApplicationContext applicationContext;

    private final org.operaton.bpm.engine.spring.SpringExpressionManager delegate;

    public SpringExpressionManager(ApplicationContext applicationContext, Map<Object, Object> beans) {
        this.applicationContext = Objects.requireNonNull(applicationContext, "applicationContext");
        this.delegate = new org.operaton.bpm.engine.spring.SpringExpressionManager(applicationContext, beans);
    }

    public SpringExpressionManager(ApplicationContext applicationContext) {
        this(applicationContext, null);
    }

    @Override
    public void addFunction(String name, Method function) {
        try {
            delegate.addFunction(name, function);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public org.operaton.bpm.engine.spring.SpringExpressionManager unwrap() {
        return delegate;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> that && delegate.equals(that.unwrap());
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }

    @Override
    public String toString() {
        return "SpringExpressionManager[" + delegate + "]";
    }
}
