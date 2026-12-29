/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The parse bound reaches the engine: a parse that holds the only slot fails the job and ends in an incident. */
class ParseBoundIncidentTest {

    static final TikaConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static TikaConnectorPlugin plugin() {
        TikaConnectorPlugin plugin = new TikaConnectorPlugin();
        plugin.setParseTimeoutMillis(1000);
        plugin.setMaxConcurrentParses(1);
        return plugin;
    }

    @AfterEach
    void releaseTheParse() {
        BlockingTestParser.RELEASE.countDown();
        BlockingTestParser.RELEASE = new CountDownLatch(1);
    }

    @Test
    @Deployment(resources = "bpmn/text-connector-async.bpmn")
    void aTimedOutParseFailsTheJobAndTheNextCallFindsNoFreeSlotAndEndsInAnIncident() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "text-connector-async",
                        Variables.putValue("document", "GIF89a".getBytes(StandardCharsets.UTF_8)));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("parse-timeout");
        engine.getManagementService().setJobRetries(job.getId(), 0);
        // the parse ignores the cancellation and still holds the only slot
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining(
                        "No parse slot became free within 1000 ms: 1 parses are running (max-concurrent-parses)");

        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage())
                .contains("took longer than the parse timeout of 1000 ms, waiting for a slot included (parse-timeout)");
    }
}
