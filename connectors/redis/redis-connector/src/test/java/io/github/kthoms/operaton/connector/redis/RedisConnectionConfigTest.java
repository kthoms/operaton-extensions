/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RedisConnectionConfigTest {

    @Test
    void defaults() {
        RedisConnectionConfig config = RedisConnectionConfig.builder("main").build();

        assertThat(config.host()).isEqualTo("localhost");
        assertThat(config.port()).isEqualTo(6379);
        assertThat(config.database()).isZero();
        assertThat(config.username()).isNull();
        assertThat(config.password()).isNull();
        assertThat(config.tls().enabled()).isFalse();
    }

    @Test
    void uriIsParsedAndRedissSwitchesTlsOn() {
        RedisConnectionConfig config = RedisConnectionConfig.builder("main")
                .uri("rediss://app:p%40ss%3Aword@cache.example.com:6380/3")
                .build();

        assertThat(config.host()).isEqualTo("cache.example.com");
        assertThat(config.port()).isEqualTo(6380);
        assertThat(config.database()).isEqualTo(3);
        assertThat(config.username()).isEqualTo("app");
        assertThat(config.password()).isEqualTo("p@ss:word");
        assertThat(config.tls().enabled()).isTrue();
        assertThat(config.tls().verifyHostname()).isTrue();
    }

    @Test
    void passwordOnlyUriAndPlainPartsAreEquivalent() {
        RedisConnectionConfig fromUri =
                RedisConnectionConfig.builder("a").uri("redis://:secret@h:1/2").build();
        RedisConnectionConfig fromParts = RedisConnectionConfig.builder("a")
                .host("h")
                .port(1)
                .database(2)
                .password("secret")
                .build();

        assertThat(fromUri.describe()).isEqualTo(fromParts.describe());
        assertThat(fromUri.username()).isNull();
        assertThat(fromUri.password()).isEqualTo("secret");
    }

    @Test
    void thePasswordIsNeverPartOfTextForms() {
        RedisConnectionConfig config = RedisConnectionConfig.builder("main")
                .username("app")
                .password("hunter2")
                .tls(new RedisConnectionConfig.Tls(true, true, null, "/ts", "tspw", "/ks", "kspw", "PKCS12"))
                .build();

        assertThat(config.toString())
                .doesNotContain("hunter2")
                .doesNotContain("tspw")
                .doesNotContain("kspw");
        assertThat(config.describe()).doesNotContain("hunter2");
        assertThat(config.toString()).contains("password=***");
    }

    @Test
    void invalidConfigurationIsRejectedWithoutQuotingThePassword() {
        assertThatThrownBy(() -> RedisConnectionConfig.builder(" ").build())
                .hasMessageContaining("name must not be blank");
        assertThatThrownBy(() -> RedisConnectionConfig.builder("a")
                        .uri("redis://h")
                        .host("x")
                        .build())
                .hasMessageContaining("either 'uri' or");
        assertThatThrownBy(
                        () -> RedisConnectionConfig.builder("a").uri("http://h").build())
                .hasMessageContaining("scheme redis or rediss");
        assertThatThrownBy(() ->
                        RedisConnectionConfig.builder("a").uri("redis://:pw@/0").build())
                .hasMessageNotContaining("pw")
                .hasMessageContaining("no host");
        assertThatThrownBy(() -> RedisConnectionConfig.builder("a")
                        .uri("redis://:pw@h:70000")
                        .build())
                .hasMessageContaining("port must be between");
        assertThatThrownBy(() -> RedisConnectionConfig.builder("a")
                        .uri("redis://:pw@h/x")
                        .build())
                .hasMessageNotContaining("pw")
                .hasMessageContaining("database number");
        assertThatThrownBy(() -> RedisConnectionConfig.builder("a")
                        .uri("redis://secretonly@h")
                        .build())
                .hasMessageNotContaining("secretonly")
                .hasMessageContaining("user:password or :password");
        assertThatThrownBy(
                        () -> RedisConnectionConfig.builder("a").username("u").build())
                .hasMessageContaining("a username needs a password");
        assertThatThrownBy(() -> RedisConnectionConfig.builder("a").database(-1).build())
                .hasMessageContaining("database must not be negative");
        assertThatThrownBy(() -> RedisConnectionConfig.builder("a")
                        .tls(new RedisConnectionConfig.Tls(true, true, "/ca.pem", "/ts", null, null, null, "PKCS12"))
                        .build())
                .hasMessageContaining("either trustStore or caCertificate");
    }

    @Test
    void connectionsResolveByNameAndDefault() {
        RedisConnectionConfig a = RedisConnectionConfig.builder("a").build();
        RedisConnectionConfig b = RedisConnectionConfig.builder("b").build();
        DeliveryFailureHandler handler = DeliveryFailureHandler.logging();

        RedisConnections one = new RedisConnections(Map.of("a", a), null, handler);
        assertThat(one.get(null).name()).isEqualTo("a");
        assertThat(one.get(" ").name()).isEqualTo("a");

        RedisConnections two = new RedisConnections(Map.of("a", a, "b", b), "b", handler);
        assertThat(two.get(null).name()).isEqualTo("b");
        assertThat(two.get("a").name()).isEqualTo("a");
        assertThat(two.names()).containsExactly("a", "b");

        RedisConnections ambiguous = new RedisConnections(Map.of("a", a, "b", b), null, handler);
        assertThatThrownBy(() -> ambiguous.get(null)).hasMessageContaining("several connections are configured [a, b]");
        assertThatThrownBy(() -> ambiguous.get("c")).hasMessageContaining("unknown connection 'c'; configured: [a, b]");
        assertThatThrownBy(() -> new RedisConnections(Map.of("a", a), "z", handler))
                .hasMessageContaining("default connection 'z' is not configured");
        assertThatThrownBy(() -> new RedisConnections(Map.of(), null, handler))
                .hasMessageContaining("at least one connection");
        assertThatThrownBy(() -> new RedisConnections(Map.of("x", a), null, handler))
                .hasMessageContaining("connection key 'x' differs from its name 'a'");
    }
}
