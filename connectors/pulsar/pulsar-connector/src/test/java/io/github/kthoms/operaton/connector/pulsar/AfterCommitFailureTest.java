/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureMode;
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
        plugin.setClientProperties(Map.of("operationTimeoutMs", "500", "lookupTimeoutMs", "1000"));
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

        // the send runs on a sender thread after the command returned
        await().atMost(Duration.ofSeconds(120))
                .untilAsserted(() -> assertThat(FAILED_TOPICS).containsExactly("lost"));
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
        // a message that cannot be queued is thrown to the caller of the engine command
        assertThatThrownBy(() ->
                        DeliveryFailureMode.THROW.handler().onRejected(message, new PulsarDeliveryException("x", null)))
                .isInstanceOf(PulsarDeliveryException.class);
        // a send that fails on a sender thread has nobody to throw to: logged only
        assertThatCode(() ->
                        DeliveryFailureMode.THROW.handler().onFailure(message, new PulsarDeliveryException("x", null)))
                .doesNotThrowAnyException();
        assertThat(DeliveryFailureMode.LOG.handler()).isNotNull();
    }
}
