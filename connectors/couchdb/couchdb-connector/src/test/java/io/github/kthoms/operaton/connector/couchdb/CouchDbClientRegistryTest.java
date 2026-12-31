/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The settings of a connection are validated when the registry is built, never at the first call. */
class CouchDbClientRegistryTest {

    private static CouchDbConnectionProperties props(Consumer<CouchDbConnectionProperties> change) {
        CouchDbConnectionProperties p = new CouchDbConnectionProperties();
        p.setUrl("http://localhost:5984");
        change.accept(p);
        return p;
    }

    private static void assertRefused(CouchDbConnectionProperties p, String... fragments) {
        assertThatThrownBy(() -> new CouchDbClientRegistry(Map.of("c", p)))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("Connection 'c'")
                .satisfies(e -> {
                    for (String fragment : fragments) {
                        assertThat(e.getMessage()).contains(fragment);
                    }
                });
    }

    @Test
    void theDefaultsAreValid() {
        CouchDbConnection connection = new CouchDbClientRegistry(Map.of("c", props(p -> {}))).connection("c");

        assertThat(connection.defaultLimit()).isEqualTo(25);
        assertThat(connection.maxLimit()).isEqualTo(10_000);
        assertThat(connection.defaultDatabase()).isNull();
        assertThat(connection).hasToString("CouchDbConnection[c]");
    }

    @Test
    void theUrlMustBeAnHttpOrHttpsUrlWithoutCredentialsOrQuery() {
        assertRefused(props(p -> p.setUrl(null)), "url is required");
        assertRefused(props(p -> p.setUrl("couch:5984")), "invalid url");
        assertRefused(props(p -> p.setUrl("ftp://localhost")), "invalid url");
        assertRefused(props(p -> p.setUrl("http://user:pw@localhost:5984")), "credentials must not be part of the url");
        assertRefused(props(p -> p.setUrl("http://localhost:5984/?x=1")), "must not have a query");
    }

    @Test
    void plainHttpToAnotherHostNeedsAllowInsecureHttp() {
        assertRefused(props(p -> p.setUrl("http://couch.example.org:5984")), "allow-insecure-http");

        CouchDbClientRegistry allowed = new CouchDbClientRegistry(Map.of(
                "c",
                props(p -> {
                    p.setUrl("http://couch.example.org:5984");
                    p.setAllowInsecureHttp(true);
                }),
                "loopback",
                props(p -> p.setUrl("http://127.0.0.1:5984")),
                "tls",
                props(p -> p.setUrl("https://couch.example.org:6984"))));
        assertThat(allowed.names()).containsExactlyInAnyOrder("c", "loopback", "tls");
    }

    @Test
    void anInvalidUrlIsNeverEchoedBecauseItMayCarryCredentials() {
        for (String url :
                List.of("ftp://app:s3cret@host", "http://app:p@ss@host", "http://app:s3cret@[bad", "app:s3cret")) {
            assertThatThrownBy(() -> new CouchDbClientRegistry(Map.of("c", props(p -> p.setUrl(url)))))
                    .isInstanceOf(CouchDbConnectorException.class)
                    .hasMessageContaining("Connection 'c'")
                    .hasMessageNotContaining("s3cret")
                    .hasMessageNotContaining("ss@host")
                    .satisfies(e -> assertThat(e.getCause()).isNull());
        }
    }

    @Test
    void aUsernameWithAColonAndSkipVerifyWithATrustStoreAreRefused() {
        assertRefused(
                props(p -> {
                    p.setUsername("app:x");
                    p.setPassword("throwaway");
                }),
                "username must not contain ':'");
        assertRefused(
                props(p -> {
                    p.setUrl("https://couch.example.org:6984");
                    p.setInsecureSkipVerify(true);
                    p.setTrustStore("/etc/ca.p12");
                }),
                "insecure-skip-verify and trust-store are both set");
    }

    @Test
    void theStringVariableLimitIsBetween1And4000() {
        assertRefused(
                props(p -> p.setStringVariableLimit(0)), "string-variable-limit must be between 1 and 4000, but is 0");
        assertRefused(props(p -> p.setStringVariableLimit(4001)), "string-variable-limit must be between 1 and 4000");
        assertThat(new CouchDbClientRegistry(Map.of(
                                "a",
                                props(p -> p.setStringVariableLimit(1)),
                                "b",
                                props(p -> p.setStringVariableLimit(4000))))
                        .connection("b")
                        .stringVariableLimit())
                .isEqualTo(4000);
        assertThat(new CouchDbConnectionProperties().getStringVariableLimit()).isEqualTo(2000);
    }

    @Test
    void credentialsComeInPairsAndTlsSettingsNeedHttps() {
        assertRefused(props(p -> p.setUsername("app")), "'username' is set but 'password' is not");
        assertRefused(props(p -> p.setPassword("throwaway")), "'password' is set but 'username' is not");
        assertRefused(props(p -> p.setInsecureSkipVerify(true)), "TLS settings", "not https");
        assertRefused(props(p -> p.setTrustStore("/etc/ca.p12")), "TLS settings");
    }

    @Test
    void limitsTimeoutsAndSizesHaveBounds() {
        assertRefused(props(p -> p.setMaxLimit(0)), "max-limit must be between 1 and 100000, but is 0");
        assertRefused(props(p -> p.setMaxLimit(100_001)), "max-limit must be between 1 and 100000");
        assertRefused(props(p -> p.setDefaultLimit(0)), "default-limit must be between 1 and max-limit");
        assertRefused(
                props(p -> {
                    p.setMaxLimit(10);
                    p.setDefaultLimit(11);
                }),
                "default-limit must be between 1 and max-limit (10), but is 11");
        assertRefused(props(p -> p.setRequestTimeout(Duration.ZERO)), "request-timeout must be positive");
        assertRefused(props(p -> p.setConnectTimeout(Duration.ofSeconds(-1))), "connect-timeout must be positive");
        assertRefused(props(p -> p.setRequestTimeout(null)), "request-timeout must be positive");
        assertRefused(props(p -> p.setMaxResponseBytes(0)), "max-response-bytes must be between 1 and 2147483638");
        assertRefused(
                props(p -> p.setMaxResponseBytes(CouchDbConnectionProperties.MAX_RESPONSE_BYTES_LIMIT + 1)),
                "max-response-bytes");

        CouchDbConnection edge = new CouchDbClientRegistry(Map.of("c", props(p -> {
                    p.setMaxLimit(1);
                    p.setDefaultLimit(1);
                    p.setMaxResponseBytes(CouchDbConnectionProperties.MAX_RESPONSE_BYTES_LIMIT);
                })))
                .connection("c");
        assertThat(edge.maxLimit()).isEqualTo(1);
    }

    @Test
    void theDefaultDatabaseMustBeAValidName() {
        assertRefused(props(p -> p.setDefaultDatabase("Inspections")), "default-database", "is not valid");
        assertThat(new CouchDbClientRegistry(Map.of("c", props(p -> p.setDefaultDatabase(" field/inspections "))))
                        .connection("c")
                        .defaultDatabase())
                .isEqualTo("field/inspections");
    }

    @Test
    void aCallWithoutConnectionUsesDefaultOrTheOnlyOne() {
        Map<String, CouchDbConnectionProperties> two = new LinkedHashMap<>();
        two.put("a", props(p -> {}));
        two.put("b", props(p -> {}));
        CouchDbClientRegistry registry = new CouchDbClientRegistry(two);
        assertThatThrownBy(() -> registry.connection(null))
                .hasMessageContaining("No 'connection' given and there is no connection called 'default'");
        assertThatThrownBy(() -> registry.connection("x")).hasMessageContaining("Unknown CouchDB connection 'x'");
        assertThat(registry.connection("b").name()).isEqualTo("b");

        assertThat(new CouchDbClientRegistry(Map.of("only", props(p -> {})))
                        .connection(" ")
                        .name())
                .isEqualTo("only");
        two.put("default", props(p -> {}));
        assertThat(new CouchDbClientRegistry(two).connection(null).name()).isEqualTo("default");
        assertThatThrownBy(() -> new CouchDbClientRegistry(Map.of()).connection(null))
                .hasMessageContaining("No CouchDB connections are configured");
    }

    @Test
    void theSettingsAreCopiedSoALaterChangeDoesNotReachTheConnection() {
        CouchDbConnectionProperties p = props(x -> x.setDefaultDatabase("first"));
        CouchDbClientRegistry registry = new CouchDbClientRegistry(Map.of("c", p));

        p.setDefaultDatabase("second");
        p.setUrl("http://couch.example.org");

        assertThat(registry.connection("c").defaultDatabase()).isEqualTo("first");
    }

    @Test
    void toStringNeverShowsThePassword() {
        CouchDbConnectionProperties p = props(x -> {
            x.setUsername("app");
            x.setPassword("throwaway-secret");
        });

        assertThat(p.toString())
                .contains("username=app")
                .contains("password=****")
                .doesNotContain("throwaway-secret");
    }
}
