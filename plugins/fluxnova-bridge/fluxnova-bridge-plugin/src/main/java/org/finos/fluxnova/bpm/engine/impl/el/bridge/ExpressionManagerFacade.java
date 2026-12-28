// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.el.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import java.lang.reflect.Method;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager;

/** The Fluxnova 7 view of an Operaton expression manager: {@code addFunction} registers the function with Operaton's. */
public final class ExpressionManagerFacade
        implements ExpressionManager, Adapter<org.operaton.bpm.engine.impl.el.ExpressionManager> {

    private final org.operaton.bpm.engine.impl.el.ExpressionManager delegate;

    public ExpressionManagerFacade(org.operaton.bpm.engine.impl.el.ExpressionManager delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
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
    public org.operaton.bpm.engine.impl.el.ExpressionManager unwrap() {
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
        return "ExpressionManager[" + delegate + "]";
    }
}
