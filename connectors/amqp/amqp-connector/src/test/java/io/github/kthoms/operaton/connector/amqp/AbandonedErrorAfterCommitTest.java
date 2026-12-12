/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.amqp.broker.AmqpBroker;
import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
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
@Deployment(resources = "bpmn/publish-connector.bpmn")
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
    static final AmqpConnectorPlugin PLUGIN = stalled();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stop() {
        HANGING.close();
    }

    private static AmqpConnectorPlugin stalled() {
        AmqpConnectorPlugin plugin = new AmqpConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main")
                        .host("localhost")
                        .port(HANGING.port())
                        .connectionTimeout(Duration.ofSeconds(1))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureHandler(
                (message, failure) -> failAndThrow(message.routingKey() + " | " + failure.getMessage()));
        return plugin;
    }

    @Test
    void withAnErrorOfTheHandlerEveryMessageStillQueuedAtShutdownIsReportedWithItsRoutingKey() {
        for (String routingKey : List.of("q-1", "q-2", "q-3")) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "publish-connector",
                            routingKey,
                            Variables.putValue("exchange", "")
                                    .putValue("routingKey", routingKey)
                                    .putValue("payload", "secret"));
        }

        AmqpBroker broker = PLUGIN.getBrokers().get("main");
        assertThatThrownBy(PLUGIN::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        // the first is connecting (interrupted by the shutdown), the other two wait for the only sender thread
        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("q-2", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("q-3", "engine shut down"));
        // the Error of the handler for q-2 did not skip q-3: both are reported exactly once
        assertThat(FAILED).filteredOn(f -> f.contains("q-2")).hasSize(1);
        assertThat(FAILED).filteredOn(f -> f.contains("q-3")).hasSize(1);
        // closing the brokers still happened although the drain threw
        assertThatThrownBy(broker::connection)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is closed");
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
