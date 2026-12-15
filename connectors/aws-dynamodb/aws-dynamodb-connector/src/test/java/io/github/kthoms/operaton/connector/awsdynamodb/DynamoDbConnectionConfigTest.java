/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class DynamoDbConnectionConfigTest {

    private static void check(Consumer<DynamoDbConnectionConfig> change) {
        DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
        config.setRegion("eu-west-1");
        change.accept(config);
        new DynamoDbConnectionRegistry(Map.of("c", config), null).close();
    }

    @Test
    void defaultsAreValid() {
        check(config -> {});
        DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
        assertThat(config.getMaxItems()).isEqualTo(100);
        assertThat(config.getMaxResponseBytes()).isEqualTo(4L * 1024 * 1024);
        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getSocketTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getCallTimeout()).isEqualTo(Duration.ofSeconds(60));
    }

    static Stream<Arguments> invalid() {
        return Stream.of(
                Arguments.of(
                        "max-items 0",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setMaxItems(0),
                        "max-items must be between 1 and 10000, was 0"),
                Arguments.of(
                        "max-items 10001",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setMaxItems(10_001),
                        "max-items must be between 1 and 10000, was 10001"),
                Arguments.of(
                        "max-response-bytes 0",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setMaxResponseBytes(0),
                        "max-response-bytes must be between 1 and 67108864, was 0"),
                Arguments.of(
                        "max-response-bytes above",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setMaxResponseBytes(64L * 1024 * 1024 + 1),
                        "max-response-bytes must be between 1 and 67108864"),
                Arguments.of(
                        "connect-timeout zero",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setConnectTimeout(Duration.ZERO),
                        "connect-timeout must be a positive duration"),
                Arguments.of(
                        "socket-timeout negative",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setSocketTimeout(Duration.ofSeconds(-1)),
                        "socket-timeout must be a positive duration"),
                Arguments.of(
                        "call-timeout null",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setCallTimeout(null),
                        "call-timeout must be a positive duration, was null"),
                Arguments.of(
                        "call-timeout below socket-timeout",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setCallTimeout(Duration.ofSeconds(29)),
                        "call-timeout (PT29S) must not be shorter than socket-timeout (PT30S)"),
                Arguments.of(
                        "ftp endpoint",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setEndpoint("ftp://dynamodb.example.com"),
                        "endpoint must use http or https, was 'ftp'"),
                Arguments.of(
                        "plain http to a remote host",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setEndpoint("http://dynamodb.example.com:8000"),
                        "plain http to a host that is not a loopback address: use https, or set allow-insecure-http=true"),
                Arguments.of(
                        "plain http to a private address",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setEndpoint("http://10.0.0.5:8000"),
                        "plain http to a host that is not a loopback address"),
                Arguments.of(
                        "endpoint without scheme",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setEndpoint("localhost:4566"),
                        "endpoint is not a valid URL: localhost:4566"),
                Arguments.of(
                        "access key alone",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setAccessKey("a"),
                        "access-key and secret-key must be set together"),
                Arguments.of(
                        "session token alone",
                        (Consumer<DynamoDbConnectionConfig>) c -> c.setSessionToken("t"),
                        "session-token requires access-key and secret-key"),
                Arguments.of(
                        "keys and profile",
                        (Consumer<DynamoDbConnectionConfig>) c -> {
                            c.setAccessKey("a");
                            c.setSecretKey("b");
                            c.setProfile("p");
                        },
                        "access-key and profile are mutually exclusive"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalid")
    void invalidConfigurationStopsTheStartupNamingTheConnectionAndTheProperty(
            String name, Consumer<DynamoDbConnectionConfig> change, String message) {
        assertThatThrownBy(() -> check(change))
                .isInstanceOf(DynamoDbConnectorException.class)
                .hasMessageStartingWith("DynamoDB connection 'c': ")
                .hasMessageContaining(message);
    }

    @ParameterizedTest(name = "{0} (allow-insecure-http {1}) is accepted")
    @CsvSource({
        "https://dynamodb.eu-west-1.amazonaws.com, false",
        "https://dynamodb.example.com:8443, false",
        "HTTPS://dynamodb.example.com, false",
        "http://localhost:4566, false",
        "http://127.0.0.1:4566, false",
        "http://127.1.2.3:4566, false",
        "http://[::1]:4566, false",
        "http://dynamodb.localhost:4566, false",
        "http://dynamodb.example.com:8000, true",
        "http://10.0.0.5:8000, true"
    })
    void transportEndpointsAreAcceptedWhereTlsOrLoopbackOrTheOptInApplies(String endpoint, boolean optIn) {
        check(config -> {
            config.setEndpoint(endpoint);
            config.setAllowInsecureHttp(optIn);
        });
    }

    @Test
    void theInsecureOptInDoesNotLiftTheSchemeRule() {
        assertThatThrownBy(() -> check(config -> {
                    config.setEndpoint("ftp://dynamodb.example.com");
                    config.setAllowInsecureHttp(true);
                }))
                .hasMessageContaining("endpoint must use http or https");
    }

    @Test
    void theBoundsThemselvesAreValid() {
        check(config -> config.setMaxItems(1));
        check(config -> config.setMaxItems(10_000));
        check(config -> config.setMaxResponseBytes(1));
        check(config -> config.setMaxResponseBytes(64L * 1024 * 1024));
        check(config -> config.setCallTimeout(config.getSocketTimeout()));
    }

    @Test
    void theCredentialsNeverAppearInToString() {
        DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
        config.setAccessKey("AKIAEXAMPLEKEY");
        config.setSecretKey("example-secret-value");
        config.setSessionToken("example-session-token");

        assertThat(config.toString())
                .contains("credentials=static")
                .doesNotContain("AKIAEXAMPLEKEY", "example-secret-value", "example-session-token");
    }

    @Test
    void blankValuesCountAsUnset() {
        DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
        config.setEndpoint(" ");
        config.setRegion("");
        config.setProfile("  ");

        assertThat(config.getEndpoint()).isNull();
        assertThat(config.getRegion()).isNull();
        assertThat(config.getProfile()).isNull();
    }

    @Test
    void aLaterChangeOfTheBeanCannotBypassTheValidation() {
        DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
        config.setRegion("eu-west-1");
        try (DynamoDbConnectionRegistry registry = new DynamoDbConnectionRegistry(Map.of("c", config), null)) {
            config.setMaxItems(0);

            assertThat(registry.connection(null).config().getMaxItems()).isEqualTo(100);
        }
    }
}
