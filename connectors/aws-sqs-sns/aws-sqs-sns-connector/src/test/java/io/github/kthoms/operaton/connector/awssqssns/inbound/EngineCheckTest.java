/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionConfig;
import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureHandler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;

/**
 * A correlating subscription needs the engine's {@code MessageCorrelationBuilderImpl#executionsOnly()}. An engine whose
 * builder is another class must fail when the consumer starts, not on every message. Such an engine cannot be built
 * from the supported versions, so the runtime service here is a stand-in that returns a foreign builder; nothing else
 * of the engine is called, and no AWS endpoint is needed (the check runs before the queue is resolved). The behaviour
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

    private static AwsConnectionRegistry registry() {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint("http://localhost:1");
        config.setRegion("us-east-1");
        config.setAccessKey("test");
        config.setSecretKey("test");
        return new AwsConnectionRegistry(Map.of("aws", config), null, DeliveryFailureHandler.logging());
    }

    @Test
    void aCorrelatingConsumerRefusesToStartOnAnEngineWithAnotherCorrelationBuilder() {
        InboundSubscription correlate = InboundSubscription.builder("payments")
                .queue("payments")
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .build();
        try (AwsConnectionRegistry registry = registry();
                SqsProcessConsumer consumer = SqsProcessConsumer.create(
                        correlate,
                        registry.connection("aws"),
                        runtimeWithForeignBuilder(),
                        2000,
                        null,
                        Duration.ofSeconds(1))) {
            assertThatThrownBy(consumer::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("can be restricted to waiting executions");
            assertThat(consumer.isRunning()).isFalse();
        }
    }
}
