/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** Closing the plugin while sends are still queued reports every unsent message to the failure handler. */
@Deployment(resources = "bpmn/sqs-send.bpmn")
class AbandonedAfterCommitTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final HangingEndpoint HANGING = new HangingEndpoint();
    static final AwsSqsSnsConnectorPlugin PLUGIN = stalled();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stop() {
        HANGING.close();
    }

    private static AwsSqsSnsConnectorPlugin stalled() {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint(HANGING.url());
        config.setRegion("us-east-1");
        config.setAccessKey("test");
        config.setSecretKey("test");
        config.setSocketTimeout(Duration.ofSeconds(30));
        AwsSqsSnsConnectorPlugin plugin = new AwsSqsSnsConnectorPlugin();
        plugin.setConnections(Map.of("aws", config));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureHandler(
                (message, failure) -> FAILED.add(message.destination() + " | " + failure.getMessage()));
        return plugin;
    }

    @Test
    void everyMessageStillQueuedAtShutdownIsReportedWithItsDestination() {
        for (String name : List.of("q-1", "q-2", "q-3")) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "sqs-send",
                            name,
                            Variables.putValue("queue", HANGING.url() + "/000000000000/" + name)
                                    .putValue("payload", "secret"));
        }

        PLUGIN.close();

        // the first is on the wire (interrupted by the shutdown), the other two wait for the only sender thread
        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("q-2", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("q-3", "engine shut down"));
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
