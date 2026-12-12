/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

/**
 * An Error thrown by the failure handler during close() skips neither the other abandoned messages nor the wait for
 * the interrupted running send; it is rethrown after them.
 */
@Deployment(resources = "bpmn/sqs-send.bpmn")
class AbandonedErrorAfterCommitTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();

    /** Records the report; the handler of the second event fails with an Error, as a broken handler may. */
    static void failAndThrow(String entry) {
        FAILED.add(entry);
        if (entry.contains("q-2") && entry.contains("engine shut down")) {
            throw new InternalError("handler broke");
        }
    }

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
                (message, failure) -> failAndThrow(message.destination() + " | " + failure.getMessage()));
        return plugin;
    }

    @Test
    void withAnErrorOfTheHandlerEveryMessageStillQueuedAtShutdownIsReportedWithItsDestination() {
        for (String name : List.of("q-1", "q-2", "q-3")) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "sqs-send",
                            name,
                            Variables.putValue("queue", HANGING.url() + "/000000000000/" + name)
                                    .putValue("payload", "secret"));
        }

        assertThatThrownBy(PLUGIN::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        // the first is on the wire (interrupted by the shutdown), the other two wait for the only sender thread
        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("q-2", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("q-3", "engine shut down"));
        // the Error of the handler for q-2 did not skip q-3: both are reported exactly once
        assertThat(FAILED).filteredOn(f -> f.contains("q-2")).hasSize(1);
        assertThat(FAILED).filteredOn(f -> f.contains("q-3")).hasSize(1);
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
