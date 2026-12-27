/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The key a send gets when the model gives none: a retry of the job sends nothing twice, a loop, a multi-instance step
 * or a second visit of the same activity sends every message (the same message text on purpose).
 */
class DefaultIdempotencyKeyTest extends AbstractWhatsappTest {

    @BeforeEach
    void prepare() {
        startEngine(config());
        deploy("wa-default-key.bpmn");
        FailOnceDelegate.CALLS.set(0);
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.LOOP", Fixtures.PHONE)));
    }

    private ProcessInstance start(String process) {
        return engine.getRuntimeService().startProcessInstanceByKey(process, Map.of("to", Fixtures.PHONE, "n", 0));
    }

    private int sends() {
        return wiremock.getAllServeEvents().size();
    }

    @Test
    void aLoopThroughTheDelegateSendsEveryPass() {
        start("wa-loop-delegate");

        assertThat(sends()).isEqualTo(2);
    }

    @Test
    void aLoopThroughTheConnectorSendsEveryPass() {
        start("wa-loop-connector");

        assertThat(sends()).isEqualTo(2);
    }

    @Test
    void parallelAndSequentialMultiInstanceStepsSendEveryInstance() {
        start("wa-multi-parallel");
        assertThat(sends()).isEqualTo(3);

        start("wa-multi-sequential");
        assertThat(sends()).isEqualTo(6);
    }

    @Test
    void aLoopInsideOneJobSendsEveryPassAndTheRetriedJobSendsNothingAgain_delegate() {
        assertLoopInOneJobIsRetriedWithoutResending("wa-loop-delegate-in-one-job");
    }

    @Test
    void aLoopInsideOneJobSendsEveryPassAndTheRetriedJobSendsNothingAgain_connector() {
        assertLoopInOneJobIsRetriedWithoutResending("wa-loop-connector-in-one-job");
    }

    private void assertLoopInOneJobIsRetriedWithoutResending(String process) {
        ProcessInstance instance = start(process);
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        // the whole loop runs in this job; the step after it fails once, so the transaction is rolled back
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("simulated failure after the send");
        assertThat(sends()).as("two passes of the loop sent before the failure").isEqualTo(2);

        Job retry = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(retry.getId()).isEqualTo(job.getId());
        engine.getManagementService().executeJob(retry.getId());

        // the retry runs the same two passes: the same two keys, so nothing is sent again
        wiremock.verify(2, postRequestedFor(urlEqualTo(SEND_PATH)));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
    }
}
