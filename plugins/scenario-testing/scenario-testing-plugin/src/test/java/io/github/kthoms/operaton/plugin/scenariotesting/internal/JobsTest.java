/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

class JobsTest {

    @Test
    void jobOfAnUnknownHandlerTypeFailsLoudly() {
        JobEntity job = mock(JobEntity.class);
        when(job.getJobHandlerType()).thenReturn("batch-seed-job");
        when(job.getId()).thenReturn("job-42");

        assertThatThrownBy(() -> Executable.Jobs.newInstance(null, job))
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented: job handler type 'batch-seed-job' (job job-42) "
                        + "is not driven by the scenario runner");
    }
}
