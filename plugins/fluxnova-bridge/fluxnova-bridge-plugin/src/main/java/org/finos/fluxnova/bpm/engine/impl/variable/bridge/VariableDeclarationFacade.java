// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.variable.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.delegate.Expression;
import org.finos.fluxnova.bpm.engine.impl.variable.VariableDeclaration;

/**
 * The Fluxnova 7 view of an Operaton {@code <property>} declaration: its name, type, source, destination and link,
 * read and written through to the Operaton declaration.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class VariableDeclarationFacade extends VariableDeclaration
        implements Adapter<org.operaton.bpm.engine.impl.variable.VariableDeclaration> {

    private final org.operaton.bpm.engine.impl.variable.VariableDeclaration delegate;

    public VariableDeclarationFacade(org.operaton.bpm.engine.impl.variable.VariableDeclaration delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.variable.VariableDeclaration unwrap() {
        return delegate;
    }

    @Override
    public String getName() {
        try {
            return delegate.getName();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setName(String name) {
        try {
            delegate.setName(name);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getType() {
        try {
            return delegate.getType();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setType(String type) {
        try {
            delegate.setType(type);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getSourceVariableName() {
        try {
            return delegate.getSourceVariableName();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setSourceVariableName(String sourceVariableName) {
        try {
            delegate.setSourceVariableName(sourceVariableName);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public Expression getSourceExpression() {
        try {
            return Bridge.toForeign(delegate.getSourceExpression(), Expression.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setSourceExpression(Expression sourceExpression) {
        try {
            delegate.setSourceExpression(
                    Bridge.toOperaton(sourceExpression, org.operaton.bpm.engine.delegate.Expression.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getDestinationVariableName() {
        try {
            return delegate.getDestinationVariableName();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setDestinationVariableName(String destinationVariableName) {
        try {
            delegate.setDestinationVariableName(destinationVariableName);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public Expression getDestinationExpression() {
        try {
            return Bridge.toForeign(delegate.getDestinationExpression(), Expression.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setDestinationExpression(Expression destinationExpression) {
        try {
            delegate.setDestinationExpression(
                    Bridge.toOperaton(destinationExpression, org.operaton.bpm.engine.delegate.Expression.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getLink() {
        try {
            return delegate.getLink();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setLink(String link) {
        try {
            delegate.setLink(link);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public Expression getLinkExpression() {
        try {
            return Bridge.toForeign(delegate.getLinkExpression(), Expression.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setLinkExpression(Expression linkExpression) {
        try {
            delegate.setLinkExpression(
                    Bridge.toOperaton(linkExpression, org.operaton.bpm.engine.delegate.Expression.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void initialize(
            org.finos.fluxnova.bpm.engine.delegate.VariableScope innerScopeInstance,
            org.finos.fluxnova.bpm.engine.delegate.VariableScope outerScopeInstance) {
        try {
            delegate.initialize(
                    Bridge.toOperaton(innerScopeInstance, org.operaton.bpm.engine.delegate.VariableScope.class),
                    Bridge.toOperaton(outerScopeInstance, org.operaton.bpm.engine.delegate.VariableScope.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void destroy(
            org.finos.fluxnova.bpm.engine.delegate.VariableScope innerScopeInstance,
            org.finos.fluxnova.bpm.engine.delegate.VariableScope outerScopeInstance) {
        try {
            delegate.destroy(
                    Bridge.toOperaton(innerScopeInstance, org.operaton.bpm.engine.delegate.VariableScope.class),
                    Bridge.toOperaton(outerScopeInstance, org.operaton.bpm.engine.delegate.VariableScope.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> adapter && delegate.equals(adapter.unwrap());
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
