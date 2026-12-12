/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.publisher.AmqpDeliveryException;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.amqp.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Three messages in one transaction, {@code THROW}, a queue of one that is already taken by an earlier publish: the
 * engine stops firing the listeners of a transaction at the first that throws, so every message must be handled before
 * the first failure is thrown. One message is queued, two are rejected and both reported; nothing is dropped silently.
 */
@Deployment(resources = {"bpmn/publish-connector.bpmn", "bpmn/publish-three.bpmn"})
class AfterCommitBatchTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final HangingEndpoint HANGING = new HangingEndpoint();

    static final AmqpConnectorPlugin PLUGIN = stalled();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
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
        plugin.setAfterCommitQueueCapacity(1);
        DeliveryFailureHandler throwing = DeliveryFailureMode.THROW.handler();
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(OutboundMessage message, AmqpDeliveryException failure) {
                FAILED.add(message.routingKey());
                throwing.onFailure(message, failure);
            }

            @Override
            public void onRejected(OutboundMessage message, AmqpDeliveryException failure) {
                REJECTED.add(message.routingKey());
                throwing.onRejected(message, failure);
            }
        });
        return plugin;
    }

    @Test
    void everyMessageOfATransactionIsHandledBeforeTheFirstFailureIsThrown() {
        RuntimeService runtime = engine.getRuntimeService();
        // the only sender thread is busy for seconds with this one
        runtime.startProcessInstanceByKey(
                "publish-connector",
                "busy",
                Variables.putValue("exchange", "")
                        .putValue("routingKey", "busy")
                        .putValue("payload", "x"));
        await().atMost(Duration.ofSeconds(10)).until(() -> HANGING.accepted() > 0);

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "publish-three",
                        "batch",
                        Variables.putValue("exchange", "")
                                .putValue("key1", "b-1")
                                .putValue("body1", "x")
                                .putValue("key2", "b-2")
                                .putValue("body2", "x")
                                .putValue("key3", "b-3")
                                .putValue("body3", "x")))
                .isInstanceOf(AmqpDeliveryException.class)
                .hasMessageContaining("routing key 'b-2'")
                .hasMessageContaining("queue is full or closed")
                .satisfies(e -> assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(s -> assertThat(s).hasMessageContaining("routing key 'b-3'")));

        assertThat(REJECTED).containsExactly("b-2", "b-3");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("batch")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
        // the message that fitted is still sent
        await().atMost(Duration.ofSeconds(120)).until(() -> FAILED.containsAll(List.of("busy", "b-1")));
        assertThat(FAILED).doesNotContain("b-2", "b-3");
    }
}
