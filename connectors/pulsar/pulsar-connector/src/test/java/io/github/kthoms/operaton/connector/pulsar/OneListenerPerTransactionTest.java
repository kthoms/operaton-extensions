/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarDeliveryException;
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
 * The engine stops firing the listeners of a transaction at the first one that throws. All messages of one command
 * therefore go through one listener: every message is queued or reported as rejected, and only then the first
 * rejection is thrown ({@code THROW}), the others suppressed.
 */
class OneListenerPerTransactionTest {

    static final StuckEndpoint STUCK = new StuckEndpoint();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final PulsarConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static PulsarConnectorPlugin plugin() {
        PulsarConnectorPlugin plugin = new PulsarConnectorPlugin();
        plugin.setServiceUrl(STUCK.url());
        plugin.setClientProperties(Map.of("operationTimeoutMs", "60000", "connectionTimeoutMs", "60000"));
        plugin.setSendTimeoutMillis(60_000);
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        DeliveryFailureHandler throwing = DeliveryFailureHandler.throwing();
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(OutboundMessage message, PulsarDeliveryException failure) {
                FAILED.add(message.topic());
                throwing.onFailure(message, failure);
            }

            @Override
            public void onRejected(OutboundMessage message, PulsarDeliveryException failure) {
                REJECTED.add(message.topic());
                throwing.onRejected(message, failure);
            }
        });
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
        STUCK.close();
    }

    @Test
    @Deployment(resources = "bpmn/send-many.bpmn")
    void everyMessageOfOneTransactionIsQueuedOrReportedAndTheFirstRejectionIsThrown() {
        SendManyDelegate.plugin = PLUGIN;
        // occupy the only sender thread: it connects to the stuck broker and stays there
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-many", Variables.putValue("prefix", "warm").putValue("count", 1));
        await().atMost(Duration.ofSeconds(10)).until(() -> STUCK.connections() > 0);

        // one place in the queue: of three messages in one transaction the first fits, the other two are rejected
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-many", Variables.putValue("prefix", "many").putValue("count", 3)));

        // rejected on the committing thread only: onFailure is for sends that failed on a sender thread
        assertThat(FAILED).noneMatch(f -> f.startsWith("many"));
        assertThat(REJECTED).containsExactly("many-2", "many-3");
        assertThat(thrown).hasStackTraceContaining("many-2").hasStackTraceContaining("was not queued");
        Throwable cause = thrown;
        while (cause.getSuppressed().length == 0 && cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertThat(cause.getSuppressed()).hasSize(1);
        assertThat(cause.getSuppressed()[0]).hasMessageContaining("many-3");
        // the transaction committed and the one message that fitted is queued exactly once
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("send-many")
                        .finished()
                        .count())
                .isEqualTo(2);
        assertThat(PLUGIN.getSender().dispatcher().queued()).isEqualTo(1);
    }
}
