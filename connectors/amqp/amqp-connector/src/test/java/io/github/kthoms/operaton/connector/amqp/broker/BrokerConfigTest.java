/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureHandler;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BrokerConfigTest {

    @Test
    void defaultsMatchALocalRabbitMq() {
        BrokerConfig config = BrokerConfig.builder("main").build();

        assertThat(config.host()).isEqualTo("localhost");
        assertThat(config.port()).isEqualTo(5672);
        assertThat(config.virtualHost()).isEqualTo("/");
        assertThat(config.username()).isEqualTo("guest");
        assertThat(config.tls().enabled()).isFalse();
    }

    @Test
    void uriIsParsedIncludingEscapedCredentialsAndVirtualHost() {
        BrokerConfig config = BrokerConfig.builder("main")
                .uri("amqps://app%40team:p%2Bss%3Aword@mq.example.org/orders%2Fprod")
                .build();

        assertThat(config.host()).isEqualTo("mq.example.org");
        assertThat(config.port()).isEqualTo(5671);
        assertThat(config.username()).isEqualTo("app@team");
        assertThat(config.password()).isEqualTo("p+ss:word");
        assertThat(config.virtualHost()).isEqualTo("orders/prod");
        assertThat(config.tls().enabled()).isTrue();
    }

    @Test
    void passwordNeverAppearsInTextualForms() {
        BrokerConfig config = BrokerConfig.builder("main")
                .uri("amqp://user:s3cr3t@localhost:5673/v")
                .build();

        assertThat(config.toString()).doesNotContain("s3cr3t").contains("password=***");
        assertThat(config.describe()).doesNotContain("s3cr3t");
    }

    @Test
    void invalidUriDoesNotEchoTheInput() {
        assertThatThrownBy(() -> BrokerConfig.builder("main")
                        .uri("amqp://user:s3cr3t@exa mple/")
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a valid URI")
                .hasMessageNotContaining("s3cr3t");
    }

    @Test
    void uriAndPartsAreMutuallyExclusive() {
        assertThatThrownBy(() -> BrokerConfig.builder("main")
                        .uri("amqp://localhost")
                        .host("other")
                        .build())
                .hasMessageContaining("either 'uri' or host");
    }

    @Test
    void invalidValuesAreRejected() {
        assertThatThrownBy(() -> BrokerConfig.builder("main").port(0).build()).hasMessageContaining("port");
        assertThatThrownBy(() ->
                        BrokerConfig.builder("main").uri("http://localhost").build())
                .hasMessageContaining("amqp or amqps");
        assertThatThrownBy(() -> BrokerConfig.builder("main")
                        .confirmTimeout(Duration.ZERO)
                        .build())
                .hasMessageContaining("confirmTimeout");
        assertThatThrownBy(() -> BrokerConfig.builder(" ").build()).hasMessageContaining("name");
    }

    @Test
    void brokersResolveByNameAndDefault() {
        BrokerConfig a = BrokerConfig.builder("a").build();
        BrokerConfig b = BrokerConfig.builder("b").build();
        DeliveryFailureHandler handler = DeliveryFailureHandler.logging();

        try (AmqpBrokers single = new AmqpBrokers(Map.of("a", a), null, handler);
                AmqpBrokers several = new AmqpBrokers(Map.of("a", a, "b", b), "b", handler);
                AmqpBrokers ambiguous = new AmqpBrokers(Map.of("a", a, "b", b), null, handler)) {
            assertThat(single.get(null).name()).isEqualTo("a");
            assertThat(several.get("").name()).isEqualTo("b");
            assertThat(several.get("a").name()).isEqualTo("a");
            assertThatThrownBy(() -> ambiguous.get(null)).hasMessageContaining("several brokers");
            assertThatThrownBy(() -> single.get("zzz")).hasMessageContaining("unknown broker 'zzz'");
        }
        assertThatThrownBy(() -> new AmqpBrokers(Map.of(), null, handler)).hasMessageContaining("at least one");
        assertThatThrownBy(() -> new AmqpBrokers(Map.of("a", a), "x", handler)).hasMessageContaining("default broker");
    }
}
