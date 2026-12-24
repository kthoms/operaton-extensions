/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A failed immediate call becomes a failed job with retries and then an incident, never a silent success (ERR-2,
 * TEST-4). The service answers throttling for the whole call; the step runs as a job (asyncBefore).
 */
class ErrorReachesEngineTest {

    static final StubEventbridge STUB = new StubEventbridge();
    static final AwsEventbridgePlugin PLUGIN = EngineSupport.plugin(STUB.config());

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void close() {
        PLUGIN.close();
        STUB.close();
    }

    @Test
    void aFailedImmediatePutFailsTheJobWithTheCodeAndAfterTheRetriesCreatesAnIncident() {
        String id = ProcessSupport.id("incident");
        String xml = EngineSupport.model(
                        id, false, "eventbridge-put-events", EngineSupport.putEventsInputs(), Map.of(), null)
                .replace("<serviceTask id=\"call\"", "<serviceTask id=\"call\" operaton:asyncBefore=\"true\"");
        ProcessSupport.deploy(engine.getProcessEngine(), id, xml);
        Map<String, Object> variables = EngineSupport.variables(EngineSupport.putEventsInputs(), Map.of());
        variables.put("source", "s");
        variables.put("detailType", "t");
        variables.put("detail", Map.of("orderId", "secret-order-77"));
        variables.put("deliveryMode", "IMMEDIATE");
        ProcessSupport.start(engine.getProcessEngine(), id, variables);

        for (int attempt = 1; attempt <= 3; attempt++) {
            Job job = engine.getManagementService()
                    .createJobQuery()
                    .processDefinitionKey(id)
                    .singleResult();
            assertThat(job.getRetries()).isEqualTo(4 - attempt);
            assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                    .hasMessageContaining("PutEvents failed: AWS answered HTTP 500 InternalFailure")
                    .hasMessageNotContaining("secret-order-77");
        }

        List<Incident> incidents =
                engine.getRuntimeService().createIncidentQuery().list();
        assertThat(incidents).singleElement().satisfies(incident -> {
            assertThat(incident.getIncidentMessage())
                    .contains("PutEvents failed")
                    .contains("InternalFailure");
            assertThat(incident.getIncidentMessage()).doesNotContain("secret-order-77");
            assertThat(incident.getActivityId()).isEqualTo("call");
        });
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .processDefinitionKey(id)
                        .singleResult()
                        .getRetries())
                .isZero();
    }
}
