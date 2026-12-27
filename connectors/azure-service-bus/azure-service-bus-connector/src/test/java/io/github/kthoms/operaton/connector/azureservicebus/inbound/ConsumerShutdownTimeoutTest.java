/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** The consumer is the one place every path to a shutdown timeout goes through. */
class ConsumerShutdownTimeoutTest {

    private static InboundSubscription subscription() {
        return InboundSubscription.builder("orders")
                .queue("q")
                .startProcess("p")
                .build();
    }

    @Test
    void theFactoryRefusesAnUnboundedOrMissingTimeout() {
        for (Duration bad : new Duration[] {
            null, Duration.ZERO, Duration.ofSeconds(-1), Duration.ofMinutes(11), Duration.ofSeconds(Long.MAX_VALUE)
        }) {
            assertThatThrownBy(() -> ServiceBusProcessConsumer.create(subscription(), null, (MessageHandler) null, bad))
                    .as("shutdown timeout " + bad)
                    .isInstanceOf(AzureServiceBusException.class)
                    .hasMessageContaining("operaton.extensions.connector.azure-service-bus.consumer.shutdown-timeout");
        }
    }

    @Test
    void theBoundsThemselvesAreAccepted() {
        for (Duration ok : new Duration[] {
            ServiceBusProcessConsumer.MIN_SHUTDOWN_TIMEOUT, ServiceBusProcessConsumer.MAX_SHUTDOWN_TIMEOUT
        }) {
            assertThat(ServiceBusProcessConsumer.create(subscription(), null, (MessageHandler) null, ok)
                            .subscription()
                            .name())
                    .isEqualTo("orders");
        }
    }
}
