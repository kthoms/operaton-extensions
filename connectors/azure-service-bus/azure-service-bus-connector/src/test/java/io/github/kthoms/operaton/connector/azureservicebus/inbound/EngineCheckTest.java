/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionConfig;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler;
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
 * of the engine is called, and no Service Bus is needed (the check runs before the entity is read).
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

    private static AzureConnectionRegistry registry() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(
                "Endpoint=sb://localhost;SharedAccessKeyName=n;SharedAccessKey=k;UseDevelopmentEmulator=true;");
        config.setEmulator(true);
        return new AzureConnectionRegistry(Map.of("azure", config), null, DeliveryFailureHandler.logging());
    }

    @Test
    void aCorrelatingConsumerRefusesToStartOnAnEngineWithAnotherCorrelationBuilder() {
        InboundSubscription correlate = InboundSubscription.builder("payments")
                .queue("q")
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .build();
        try (AzureConnectionRegistry registry = registry();
                ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                        correlate, registry.connection("azure"), runtimeWithForeignBuilder(), Duration.ofSeconds(1))) {
            assertThatThrownBy(consumer::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("can be restricted to waiting executions");
            assertThat(consumer.isRunning()).isFalse();
        }
    }
}
