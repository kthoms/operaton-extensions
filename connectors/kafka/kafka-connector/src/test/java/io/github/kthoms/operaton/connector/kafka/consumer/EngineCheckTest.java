/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.kafka.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.kafka.producer.KafkaRecordSender;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.producer.MockProducer;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;

/**
 * A correlating subscription needs the engine's {@code MessageCorrelationBuilderImpl#executionsOnly()}. An engine whose
 * builder is another class must fail when the consumer starts, not on every record. Such an engine cannot be built
 * from the supported versions, so the runtime service here is a stand-in that returns a foreign builder; nothing else
 * of the engine is called, and no broker is needed (the check runs before any Kafka client is created). The
 * behaviour with the real engine is {@link CorrelationEventsTest}.
 */
class EngineCheckTest {

    private static RuntimeService runtimeWithForeignBuilder() {
        MessageCorrelationBuilder foreign = (MessageCorrelationBuilder) Proxy.newProxyInstance(
                EngineCheckTest.class.getClassLoader(),
                new Class<?>[] {MessageCorrelationBuilder.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        return (RuntimeService) Proxy.newProxyInstance(
                EngineCheckTest.class.getClassLoader(),
                new Class<?>[] {RuntimeService.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("createMessageCorrelation")) {
                        return foreign;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
    }

    @Test
    void aCorrelatingConsumerRefusesToStartOnAnEngineWithAnotherCorrelationBuilder() {
        InboundSubscription correlate = InboundSubscription.builder("payments")
                .topics("payments")
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .build();
        try (KafkaRecordSender sender = new KafkaRecordSender(
                        new MockProducer<byte[], byte[]>(), Duration.ofSeconds(1), DeliveryFailureHandler.logging());
                KafkaProcessConsumer consumer = KafkaProcessConsumer.create(
                        correlate,
                        Map.of("bootstrap.servers", "localhost:1"),
                        runtimeWithForeignBuilder(),
                        2000,
                        null,
                        sender,
                        Duration.ofSeconds(1))) {
            assertThatThrownBy(consumer::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("can be restricted to waiting executions");
            assertThat(consumer.isRunning()).isFalse();
        }
    }

    @Test
    void aStartingConsumerDoesNotNeedTheCorrelationSwitch() {
        InboundSubscription start = InboundSubscription.builder("orders")
                .topics("orders")
                .startProcess("order-process")
                .onPoison(PoisonHandling.SKIP)
                .build();
        RuntimeService foreign = runtimeWithForeignBuilder();
        try (KafkaProcessConsumer consumer = KafkaProcessConsumer.create(
                start, Map.of("bootstrap.servers", "localhost:1"), foreign, 2000, null, null, Duration.ofSeconds(1))) {
            // creating and starting must not touch the correlation builder (the stand-in fails any other call)
            consumer.start();
            assertThat(consumer.isRunning()).isTrue();
        }
    }
}
