/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.amqp.broker.AmqpBroker;
import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureHandler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;

/**
 * A correlating subscription needs the engine's {@code MessageCorrelationBuilderImpl#executionsOnly()}. An engine whose
 * builder is another class must fail when the consumer starts, not on every message. Such an engine cannot be built
 * from the supported versions, so the runtime service here is a stand-in that returns a foreign builder; nothing else
 * of the engine is called, and no broker is needed (the check runs before any connection is opened). The behaviour
 * with the real engine is {@link CorrelationEventsTest}.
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
        AmqpSubscription correlate = AmqpSubscription.builder("payments")
                .queue("payments")
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .build();
        BrokerConfig config =
                BrokerConfig.builder("main").host("localhost").port(1).build();
        try (AmqpBroker broker = new AmqpBroker(config, DeliveryFailureHandler.logging());
                AmqpProcessConsumer consumer = AmqpProcessConsumer.create(
                        correlate, broker, runtimeWithForeignBuilder(), 2000, null, Duration.ofSeconds(1))) {
            assertThatThrownBy(consumer::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("can be restricted to waiting executions");
            assertThat(consumer.isRunning()).isFalse();
        }
    }
}
