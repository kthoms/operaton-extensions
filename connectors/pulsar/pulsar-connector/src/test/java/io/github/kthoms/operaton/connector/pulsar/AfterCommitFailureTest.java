/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarDeliveryException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** A broker that cannot be reached: the process stays committed, the failure is reported. No container needed. */
class AfterCommitFailureTest {

    static final List<String> FAILED_TOPICS = new CopyOnWriteArrayList<>();

    static final PulsarConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static PulsarConnectorPlugin unreachable() {
        PulsarConnectorPlugin plugin = EngineSupport.plugin("pulsar://localhost:1");
        plugin.setClientProperties(Map.of("operationTimeoutMs", "500"));
        plugin.setSendTimeoutMillis(1000);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED_TOPICS.add(message.topic()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/produce-connector.bpmn")
    void processIsCommittedAndTheFailureHandlerIsCalled() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "produce-connector", Variables.putValue("topic", "lost").putValue("payload", "x"));

        assertThat(FAILED_TOPICS).containsExactly("lost");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void sendNowReportsTheFailure() {
        assertThatThrownBy(() ->
                        PLUGIN.getSender().sendNow(OutboundMessage.builder("t").build()))
                .isInstanceOf(PulsarDeliveryException.class)
                .hasMessageContaining("topic 't'");
    }

    @Test
    void throwModeThrowsFromTheCommit() {
        OutboundMessage message = OutboundMessage.builder("t").build();
        assertThat(DeliveryFailureMode.THROW.handler()).isNotNull();
        assertThatThrownBy(() ->
                        DeliveryFailureMode.THROW.handler().onFailure(message, new PulsarDeliveryException("x", null)))
                .isInstanceOf(PulsarDeliveryException.class);
        assertThat(DeliveryFailureMode.LOG.handler()).isNotNull();
    }
}
