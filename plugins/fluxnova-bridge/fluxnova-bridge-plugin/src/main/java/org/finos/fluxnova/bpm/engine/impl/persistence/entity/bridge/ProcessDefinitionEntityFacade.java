// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;

/**
 * The Fluxnova 7 view of an Operaton process definition entity, as a parse listener receives it in
 * {@code parseProcess} (and as {@code ActivityImpl#getProcessDefinition} returns it): the {@code ProcessDefinition}
 * members, which it also serves for any {@code ProcessDefinition} slot holding an Operaton entity (being the more
 * specific mapping). Every other member is inherited and throws {@code NotImplemented}.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class ProcessDefinitionEntityFacade extends ProcessDefinitionEntity
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity> {

    private final org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity delegate;

    public ProcessDefinitionEntityFacade(
            org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity unwrap() {
        return delegate;
    }

    @Override
    public String getCategory() {
        try {
            return delegate.getCategory();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getDeploymentId() {
        try {
            return delegate.getDeploymentId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getDiagramResourceName() {
        try {
            return delegate.getDiagramResourceName();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public Integer getHistoryTimeToLive() {
        try {
            return delegate.getHistoryTimeToLive();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getId() {
        try {
            return delegate.getId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getKey() {
        try {
            return delegate.getKey();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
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
    public String getResourceName() {
        try {
            return delegate.getResourceName();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getTenantId() {
        try {
            return delegate.getTenantId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public int getVersion() {
        try {
            return delegate.getVersion();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getDescription() {
        try {
            return delegate.getDescription();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getVersionTag() {
        try {
            return delegate.getVersionTag();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean hasStartFormKey() {
        try {
            return delegate.hasStartFormKey();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean isStartableInTasklist() {
        try {
            return delegate.isStartableInTasklist();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean isSuspended() {
        try {
            return delegate.isSuspended();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public org.finos.fluxnova.bpm.engine.impl.pvm.process.ProcessDefinitionImpl getProcessDefinition() {
        try {
            return io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge.toForeign(
                    delegate.getProcessDefinition(),
                    org.finos.fluxnova.bpm.engine.impl.pvm.process.ProcessDefinitionImpl.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public java.util.List<org.finos.fluxnova.bpm.engine.impl.pvm.process.ActivityImpl> getActivities() {
        try {
            return io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge.toForeign(
                    delegate.getActivities(),
                    java.util.List.class,
                    org.finos.fluxnova.bpm.engine.impl.pvm.process.ActivityImpl.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean isSubProcessScope() {
        try {
            return delegate.isSubProcessScope();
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
