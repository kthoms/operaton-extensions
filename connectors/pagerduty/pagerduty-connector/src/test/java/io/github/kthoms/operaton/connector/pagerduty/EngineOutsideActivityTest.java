/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A call inside an engine command but outside any activity has a command context and no BPMN
 * execution context ({@code Context.getBpmnExecutionContext()} returns null on Operaton 2.0 and
 * 2.1): the missing dedup key is reported as a parameter error, never as a NullPointerException.
 */
class EngineOutsideActivityTest extends AbstractEngineTest {

    @Test
    void triggerWithoutDedupKeyOutsideActivityReportsParameterError() {
        Map<String, Object> parameters =
                Map.of("operation", "trigger", "summary", "Disk full", "source", "host-1", "severity", "critical");

        Throwable thrown = catchThrowable(() -> engine.getProcessEngineConfiguration()
                .getCommandExecutorTxRequired()
                .execute(commandContext -> PagerDutyRegistry.current().execute(parameters)));

        assertThat(thrown)
                .isNotInstanceOf(NullPointerException.class)
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("parameter 'dedupKey' is required when the call runs outside a process instance");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }
}
