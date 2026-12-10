/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class LambdaRegistryTest {

    private static final String ACCESS_KEY = "AKIATESTACCESS7777";
    private static final String SECRET_KEY = "s3cr3t-Distinctive-KEY-9f8e7d6c";

    private static LambdaConfig valid() {
        LambdaConfig config = new LambdaConfig();
        config.setRegion("eu-west-1");
        config.setAccessKey(ACCESS_KEY);
        config.setSecretKey(SECRET_KEY);
        return config;
    }

    static Stream<Arguments> invalidConfigurations() {
        return Stream.of(
                Arguments.of(
                        "access key alone",
                        (Consumer<LambdaConfig>) c -> c.setSecretKey(null),
                        "access-key and secret-key must be set together"),
                Arguments.of(
                        "secret key alone",
                        (Consumer<LambdaConfig>) c -> c.setAccessKey(null),
                        "access-key and secret-key must be set together"),
                Arguments.of(
                        "session token without keys",
                        (Consumer<LambdaConfig>) c -> {
                            c.setAccessKey(null);
                            c.setSecretKey(null);
                            c.setSessionToken("t");
                        },
                        "session-token requires access-key and secret-key"),
                Arguments.of(
                        "keys and profile",
                        (Consumer<LambdaConfig>) c -> c.setProfile("p"),
                        "access-key and profile are mutually exclusive"),
                Arguments.of(
                        "endpoint without scheme",
                        (Consumer<LambdaConfig>) c -> c.setEndpoint("localhost:4566"),
                        "endpoint is not a valid URL"),
                Arguments.of(
                        "zero sync limit",
                        (Consumer<LambdaConfig>) c -> c.setMaxSyncPayloadBytes(0),
                        "max-sync-payload-bytes must be between 1 and 6291456"),
                Arguments.of(
                        "sync limit above Lambda's",
                        (Consumer<LambdaConfig>) c -> c.setMaxSyncPayloadBytes(6L * 1024 * 1024 + 1),
                        "max-sync-payload-bytes must be between 1 and 6291456"),
                Arguments.of(
                        "async limit above Lambda's",
                        (Consumer<LambdaConfig>) c -> c.setMaxAsyncPayloadBytes(1024L * 1024 + 1),
                        "max-async-payload-bytes must be between 1 and 1048576"),
                Arguments.of(
                        "negative async limit",
                        (Consumer<LambdaConfig>) c -> c.setMaxAsyncPayloadBytes(-1),
                        "max-async-payload-bytes must be between 1 and 1048576"),
                Arguments.of(
                        "zero connect timeout",
                        (Consumer<LambdaConfig>) c -> c.setConnectTimeout(Duration.ZERO),
                        "connect-timeout must be a positive duration"),
                Arguments.of(
                        "negative socket timeout",
                        (Consumer<LambdaConfig>) c -> c.setSocketTimeout(Duration.ofSeconds(-1)),
                        "socket-timeout must be a positive duration"),
                Arguments.of(
                        "zero attempts",
                        (Consumer<LambdaConfig>) c -> c.setMaxAttempts(0),
                        "max-attempts must be between 1 and 10"),
                Arguments.of(
                        "eleven attempts",
                        (Consumer<LambdaConfig>) c -> c.setMaxAttempts(11),
                        "max-attempts must be between 1 and 10"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidConfigurations")
    void invalidConfigurationStopsTheStartup(String name, Consumer<LambdaConfig> change, String message) {
        LambdaConfig config = valid();
        change.accept(config);

        assertThatThrownBy(() -> new LambdaRegistry(Map.of("main", config), null))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("Lambda connection 'main': ")
                .hasMessageContaining(message);
    }

    @Test
    void validationMessagesNeverContainTheCredentials() {
        LambdaConfig config = valid();
        config.setProfile("p");

        assertThatThrownBy(() -> new LambdaRegistry(Map.of("main", config), null))
                .hasMessageContaining("mutually exclusive")
                .message()
                .doesNotContain(ACCESS_KEY)
                .doesNotContain(SECRET_KEY);
    }

    @Test
    void theDefaultSocketTimeoutKeepsOneAttemptBelowTheDefaultJobLock() {
        LambdaConfig config = new LambdaConfig();

        assertThat(config.getSocketTimeout()).isEqualTo(Duration.ofMinutes(4));
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(250));
        assertThat(config.worstCaseCall().toMillis()).isLessThan(300_000L);
    }

    @Test
    void worstCaseCallMultipliesTheAttempts() {
        LambdaConfig config = new LambdaConfig();
        config.setConnectTimeout(Duration.ofSeconds(10));
        config.setSocketTimeout(Duration.ofSeconds(50));
        config.setMaxAttempts(3);

        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(180));
    }

    @Test
    void connectionsReachingTheJobLockAreNamed() {
        LambdaConfig slow = valid();
        slow.setSocketTimeout(Duration.ofMinutes(10));
        LambdaConfig fast = valid();
        fast.setSocketTimeout(Duration.ofSeconds(20));
        LambdaConfig exactlyAtTheLock = valid();
        exactlyAtTheLock.setConnectTimeout(Duration.ofSeconds(10));
        exactlyAtTheLock.setSocketTimeout(Duration.ofSeconds(290));
        Map<String, LambdaConfig> all = new LinkedHashMap<>();
        all.put("slow", slow);
        all.put("fast", fast);
        all.put("edge", exactlyAtTheLock);

        try (LambdaRegistry registry = new LambdaRegistry(all, "fast")) {
            assertThat(registry.connectionsReaching(300_000L)).containsExactly("slow", "edge");
            assertThat(registry.connectionsReaching(300_001L)).containsExactly("slow");
        }
    }

    @Test
    void defaultsAreTheDocumentedLambdaLimits() {
        LambdaConfig config = new LambdaConfig();

        assertThat(config.getMaxSyncPayloadBytes()).isEqualTo(6_291_456L);
        assertThat(config.getMaxAsyncPayloadBytes()).isEqualTo(1_048_576L);
        assertThat(config.getMaxAttempts()).isEqualTo(1);
    }

    @Test
    void theLimitsMayBeLoweredToTheirCeilingButNotRaised() {
        LambdaConfig config = valid();
        config.setMaxSyncPayloadBytes(6L * 1024 * 1024);
        config.setMaxAsyncPayloadBytes(256L * 1024);

        try (LambdaRegistry registry = new LambdaRegistry(Map.of("main", config), null)) {
            assertThat(registry.connection(null).payloadLimit(InvocationType.EVENT))
                    .isEqualTo(262_144);
            assertThat(registry.connection(null).payloadLimit(InvocationType.REQUEST_RESPONSE))
                    .isEqualTo(6_291_456);
        }
    }

    @Test
    void noConnectionsIsRefused() {
        assertThatThrownBy(() -> new LambdaRegistry(Map.of(), null))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("No Lambda connection configured");
    }

    @Test
    void unknownDefaultConnectionIsRefused() {
        assertThatThrownBy(() -> new LambdaRegistry(Map.of("main", valid()), "other"))
                .hasMessageContaining("The default Lambda connection 'other' is not configured; configured: [main]");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void stringVariableLimitOutsideOneTo4000IsRefused(int limit) {
        assertThatThrownBy(() -> new LambdaRegistry(Map.of("main", valid()), null, limit))
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void stringVariableLimitDefaultsTo2000() {
        try (LambdaRegistry registry = new LambdaRegistry(Map.of("main", valid()), null)) {
            assertThat(registry.stringVariableLimit()).isEqualTo(2000);
        }
    }

    @Test
    void theOnlyConnectionIsTheDefaultButSeveralNeedOne() {
        Map<String, LambdaConfig> two = new LinkedHashMap<>();
        two.put("a", valid());
        two.put("b", valid());

        try (LambdaRegistry one = new LambdaRegistry(Map.of("only", valid()), null);
                LambdaRegistry several = new LambdaRegistry(two, null);
                LambdaRegistry withDefault = new LambdaRegistry(two, "b")) {
            assertThat(one.connection(null).name()).isEqualTo("only");
            assertThat(withDefault.connection("").name()).isEqualTo("b");
            assertThat(withDefault.connection("a").name()).isEqualTo("a");
            assertThatThrownBy(() -> several.connection(null))
                    .hasMessageContaining("No 'connection' given and no default connection configured");
            assertThatThrownBy(() -> several.connection("c"))
                    .hasMessageContaining("Unknown Lambda connection 'c'; configured connections: [a, b]");
        }
    }

    @Test
    void closedRegistryRefusesCalls() {
        LambdaRegistry registry = new LambdaRegistry(Map.of("main", valid()), null);
        registry.close();

        assertThatThrownBy(() -> registry.connection(null)).hasMessageContaining("registry is closed");
    }

    @Test
    void credentialsNeverAppearInToString() {
        assertThat(valid().toString())
                .doesNotContain(ACCESS_KEY)
                .doesNotContain(SECRET_KEY)
                .contains("credentials=static");
    }
}
