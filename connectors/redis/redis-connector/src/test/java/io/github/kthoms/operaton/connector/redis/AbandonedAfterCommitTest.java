/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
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

/** Closing the plugin while commands are still queued reports every unsent command to the failure handler. */
@Deployment(resources = "bpmn/xadd.bpmn")
class AbandonedAfterCommitTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final HangingEndpoint HANGING = new HangingEndpoint();
    static final RedisConnectorPlugin PLUGIN = stalled();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stop() {
        HANGING.close();
    }

    private static RedisConnectorPlugin stalled() {
        RedisConnectorPlugin plugin = new RedisConnectorPlugin();
        plugin.setConnections(Map.of(
                "main",
                RedisConnectionConfig.builder("main")
                        .host("localhost")
                        .port(HANGING.port())
                        .connectTimeout(Duration.ofSeconds(1))
                        .commandTimeout(Duration.ofSeconds(20))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureHandler(
                (description, failure) -> FAILED.add(description + " | " + failure.getMessage()));
        return plugin;
    }

    @Test
    void everyCommandStillQueuedAtShutdownIsReportedWithItsStream() {
        for (String stream : List.of("q-1", "q-2", "q-3")) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "xadd", stream, Variables.putValue("stream", stream).putValue("orderId", "secret"));
        }

        PLUGIN.close();

        // the first is connecting (interrupted by the shutdown), the other two wait for the only sender thread
        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("q-2", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("q-3", "engine shut down"));
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
