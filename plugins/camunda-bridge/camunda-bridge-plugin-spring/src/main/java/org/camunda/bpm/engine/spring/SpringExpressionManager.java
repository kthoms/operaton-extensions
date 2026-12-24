// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.spring;

import io.github.kthoms.operaton.plugin.camundabridge.core.NotImplemented;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;
import org.camunda.bpm.engine.impl.el.ExpressionManager;
import org.springframework.context.ApplicationContext;

/**
 * Camunda 7's expression manager over a Spring application context. An instance wraps Operaton's
 * {@code SpringExpressionManager} over the same context and beans (so building one fails like Operaton's does when
 * the context is missing); Camunda 7's is a {@code JuelExpressionManager}, a type the bridge does not declare, so the
 * class implements {@link ExpressionManager} only (the bridge's declaration has {@code addFunction}; {@code createExpression}
 * returns a type the bridge does not declare). Registering a function through it is not backed: {@code addFunction}
 * throws {@code NotImplemented}, as do {@code ProcessEngineConfigurationImpl.getExpressionManager}
 * and {@code setExpressionManager}, which would hand it to the engine.
 */
public class SpringExpressionManager implements ExpressionManager {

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
        throw NotImplemented.of(SpringExpressionManager.class, "addFunction");
    }
}
