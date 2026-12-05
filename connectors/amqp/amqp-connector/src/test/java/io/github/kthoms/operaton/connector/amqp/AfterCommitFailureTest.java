/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.publisher.AmqpDeliveryException;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.amqp.publisher.OutboundMessage;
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

/** A broker that cannot be reached: the process stays committed, the failure is reported. */
class AfterCommitFailureTest {

    static final List<String> FAILED_ROUTING_KEYS = new CopyOnWriteArrayList<>();

    static final AmqpConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static AmqpConnectorPlugin unreachable() {
        AmqpConnectorPlugin plugin = new AmqpConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main")
                        .host("localhost")
                        .port(1)
                        .connectionTimeout(Duration.ofMillis(500))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED_ROUTING_KEYS.add(message.routingKey()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/publish-connector.bpmn")
    void processIsCommittedAndTheFailureHandlerIsCalled() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "publish-connector",
                        Variables.putValue("exchange", "")
                                .putValue("routingKey", "lost")
                                .putValue("payload", "x"));

        assertThat(FAILED_ROUTING_KEYS).containsExactly("lost");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void sendNowReportsTheFailureWithoutCredentials() {
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .sendNow(OutboundMessage.builder().build()))
                .isInstanceOf(AmqpDeliveryException.class)
                .hasMessageContaining("localhost:1")
                .hasMessageNotContaining("guest");
    }

    @Test
    void throwModeThrowsFromTheCommit() {
        OutboundMessage message = OutboundMessage.builder().build();
        assertThatThrownBy(() -> DeliveryFailureMode.THROW.handler().onFailure(message, new AmqpDeliveryException("x")))
                .isInstanceOf(AmqpDeliveryException.class);
    }
}
