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
import java.util.Date;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.MessageEntity;

/**
 * The Fluxnova 7 view of an Operaton message job (a batch job, the job a batch job declaration creates): the {@code Job} members and the job handler type and configuration, which a test library reads to find out what a job does. Every other member is inherited and throws {@code NotImplemented}.
 */
public final class MessageEntityFacade extends MessageEntity
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.MessageEntity> {

    private final org.operaton.bpm.engine.impl.persistence.entity.MessageEntity delegate;

    public MessageEntityFacade(org.operaton.bpm.engine.impl.persistence.entity.MessageEntity delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.MessageEntity unwrap() {
        return delegate;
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
    public Date getDuedate() {
        try {
            return delegate.getDuedate();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getRootProcessInstanceId() {
        try {
            return delegate.getRootProcessInstanceId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getProcessInstanceId() {
        try {
            return delegate.getProcessInstanceId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getProcessDefinitionId() {
        try {
            return delegate.getProcessDefinitionId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getProcessDefinitionKey() {
        try {
            return delegate.getProcessDefinitionKey();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getExecutionId() {
        try {
            return delegate.getExecutionId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public int getRetries() {
        try {
            return delegate.getRetries();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getExceptionMessage() {
        try {
            return delegate.getExceptionMessage();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getFailedActivityId() {
        try {
            return delegate.getFailedActivityId();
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
    public String getJobDefinitionId() {
        try {
            return delegate.getJobDefinitionId();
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
    public long getPriority() {
        try {
            return delegate.getPriority();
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
    public Date getCreateTime() {
        try {
            return delegate.getCreateTime();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getBatchId() {
        try {
            return delegate.getBatchId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getJobHandlerType() {
        try {
            return delegate.getJobHandlerType();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getJobHandlerConfigurationRaw() {
        try {
            return delegate.getJobHandlerConfigurationRaw();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getType() {
        return delegate.getType();
    }

    @Override
    public boolean isExclusive() {
        try {
            return delegate.isExclusive();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setExclusive(boolean isExclusive) {
        try {
            delegate.setExclusive(isExclusive);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void delete() {
        try {
            delegate.delete();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void delete(boolean incidentResolved) {
        try {
            delegate.delete(incidentResolved);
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
        return "MessageEntity[" + delegate + "]";
    }
}
