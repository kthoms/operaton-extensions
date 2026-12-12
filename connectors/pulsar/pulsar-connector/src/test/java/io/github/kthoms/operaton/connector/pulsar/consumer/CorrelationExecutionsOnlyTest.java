/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.pulsar.EngineSupport;
import io.github.kthoms.operaton.connector.pulsar.PulsarBroker;
import io.github.kthoms.operaton.connector.pulsar.PulsarConnectorPlugin;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * A correlating subscription reaches a waiting instance and nothing else. The same message name is used by a message
 * start event and by an intermediate catch event; without {@code executionsOnly} a message that finds no waiting
 * instance would start a new process through the start event.
 */
@Deployment(resources = "bpmn/both.bpmn")
class CorrelationExecutionsOnlyTest {

    static final PulsarBroker BROKER = PulsarBroker.start();
    static final PulsarConnectorPlugin PLUGIN = EngineSupport.plugin(BROKER.serviceUrl());

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private PulsarProcessConsumer consumer;

    @AfterEach
    void stop() {
        if (consumer != null) {
            consumer.close();
        }
    }

    @AfterAll
    static void closeAll() {
        PLUGIN.close();
        BROKER.close();
    }

    private void correlating(String topic) {
        consumer = PulsarProcessConsumer.create(
                InboundSubscription.builder("correlate-both")
                        .topics(topic)
                        .correlateMessage("start_or_continue")
                        .businessKey("key")
                        .maxAttempts(0)
                        .retryBackoff(Duration.ofMillis(200))
                        .build(),
                PLUGIN.getSender().client(),
                engine.getRuntimeService(),
                PLUGIN.getSender(),
                Duration.ofSeconds(10));
        consumer.start();
    }

    private long startedByTheMessage() {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("starts-on-both")
                .count();
    }

    @Test
    void aMessageThatFindsNoWaitingInstanceDoesNotStartOneThroughTheMessageStartEvent() {
        String topic = PulsarBroker.topic("both-none");
        correlating(topic);

        BROKER.send(topic, "nobody", "{}");

        // the message is delivered and its correlation fails on every attempt; no instance appears
        await().during(Duration.ofSeconds(3))
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(startedByTheMessage()).isZero());
    }

    @Test
    void aMessageCorrelatesWithTheWaitingCatchEventAndStartsNothing() {
        String topic = PulsarBroker.topic("both-waiting");
        correlating(topic);
        engine.getRuntimeService().startProcessInstanceByKey("waits-on-both", "k1", Variables.createVariables());

        BROKER.send(topic, "k1", "{}");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(engine.getTaskService()
                                .createTaskQuery()
                                .taskDefinitionKey("BothAfter")
                                .count())
                        .isEqualTo(1));
        assertThat(startedByTheMessage()).isZero();
    }
}
