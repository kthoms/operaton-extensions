/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.broker.JmsBroker;
import jakarta.jms.JMSContext;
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
 * An Error thrown by the failure handler during close() skips neither the other abandoned messages nor the closing of
 * the brokers; it is rethrown after them.
 */
class AbandonedErrorAfterCommitTest {

    static final StuckBroker STUCK = new StuckBroker();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final JmsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stop() {
        STUCK.close();
    }

    /** Records the report; the handler of the second message fails with an Error, as a broken handler may. */
    static void failAndThrow(String entry) {
        FAILED.add(entry);
        if (entry.contains("stuck-2") && entry.contains("engine shut down")) {
            throw new InternalError("handler broke");
        }
    }

    private static JmsConnectorPlugin plugin() {
        JmsConnectorPlugin plugin = new JmsConnectorPlugin();
        plugin.setBrokers(
                Map.of("main", BrokerConfig.builder("main", STUCK.factory()).build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureHandler(
                (message, failure) -> failAndThrow(message.destination() + " | " + failure.getMessage()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void withAnErrorOfTheHandlerEveryMessageStillQueuedAtShutdownIsReportedAndTheBrokersAreClosed() {
        for (String destination : List.of("stuck-1", "stuck-2", "stuck-3")) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "send-connector",
                            Variables.putValue("destination", destination).putValue("payload", "x"));
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> STUCK.connections() > 0);
        JmsBroker broker = PLUGIN.getBrokers().get("main");

        assertThatThrownBy(PLUGIN::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        assertThat(FAILED).filteredOn(f -> f.contains("stuck-2")).hasSize(1);
        assertThat(FAILED).filteredOn(f -> f.contains("stuck-3")).hasSize(1);
        // closing the brokers still happened although the drain threw
        assertThatThrownBy(() -> broker.openSession(JMSContext.AUTO_ACKNOWLEDGE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is closed");
    }
}
