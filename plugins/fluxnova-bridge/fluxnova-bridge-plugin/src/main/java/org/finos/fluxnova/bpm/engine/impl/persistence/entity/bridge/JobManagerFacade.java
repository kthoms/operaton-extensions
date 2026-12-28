// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobEntity;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobManager;

/**
 * The Fluxnova 7 view of Operaton's job manager ({@code CommandContext.getJobManager()}). Backed:
 * {@code insertAndHintJobExecutor} and {@code findJobsByJobDefinitionId} (what a custom batch handler creates and
 * deletes its batch jobs with); every other member is inherited and throws {@code NotImplemented}.
 */
public final class JobManagerFacade extends JobManager
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.JobManager> {

    private final org.operaton.bpm.engine.impl.persistence.entity.JobManager delegate;

    public JobManagerFacade(org.operaton.bpm.engine.impl.persistence.entity.JobManager delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.JobManager unwrap() {
        return delegate;
    }

    @Override
    public void insertAndHintJobExecutor(JobEntity jobEntity) {
        try {
            delegate.insertAndHintJobExecutor(
                    Bridge.toOperaton(jobEntity, org.operaton.bpm.engine.impl.persistence.entity.JobEntity.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<JobEntity> findJobsByJobDefinitionId(String jobDefinitionId) {
        try {
            List<JobEntity> jobs = new ArrayList<>();
            for (org.operaton.bpm.engine.impl.persistence.entity.JobEntity job :
                    delegate.findJobsByJobDefinitionId(jobDefinitionId)) {
                jobs.add(Bridge.toForeign(job, JobEntity.class));
            }
            return jobs;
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
        return "JobManager[" + delegate + "]";
    }
}
