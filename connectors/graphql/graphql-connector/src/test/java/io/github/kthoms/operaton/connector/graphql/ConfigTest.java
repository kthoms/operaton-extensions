/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Startup validation (ERR-5, CFG-7), secrets in {@code toString()} (SEC-2) and the lifecycle of registry and plugin. */
class ConfigTest {

    private static GraphqlEndpointConfig config(Consumer<GraphqlEndpointConfig> change) {
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl("https://api.acme.example/graphql");
        config.setAuthentication("none");
        change.accept(config);
        return config;
    }

    private static GraphqlRegistry registry(GraphqlEndpointConfig config) {
        return new GraphqlRegistry(Map.of("main", config), null);
    }

    @Test
    void aMinimalConfigurationIsValidAndHasTheDocumentedDefaults() {
        GraphqlEndpointConfig config = config(c -> {});
        try (GraphqlRegistry registry = registry(config)) {
            assertThat(registry.endpoint(null).name()).isEqualTo("main");
        }
        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(3));
        assertThat(config.getMaxRetries()).isEqualTo(3);
        assertThat(config.getRetryDelay()).isEqualTo(Duration.ofSeconds(1));
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getStringVariableLimit()).isEqualTo(2000);
    }

    @Test
    void noEndpointAtAllStopsTheStartup() {
        assertThatThrownBy(() -> new GraphqlRegistry(Map.of(), null))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("No GraphQL endpoint configured")
                .hasMessageContaining("operaton.extensions.connector.graphql.endpoints");
        assertThatThrownBy(() -> new GraphqlRegistry(null, null)).isInstanceOf(GraphqlException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://api.acme.example/graphql",
                "ftp://api.acme.example/graphql",
                "/graphql",
                "api.acme.example/graphql",
                "https://user:pw@api.acme.example/graphql",
                "https://api.acme.example/graphql?key=abc",
                "https://api.acme.example/graphql#frag",
                "https://",
                "https://api.acme.example:notaport/graphql"
            })
    void anUrlThatIsNotSecureAbsoluteAndPlainIsRefused(String url) {
        assertThatThrownBy(() -> registry(config(c -> c.setUrl(url))))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("GraphQL endpoint 'main': url")
                .hasMessageNotContaining("user:pw")
                .hasMessageNotContaining("key=abc");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8080/graphql", "http://127.0.0.1/graphql", "http://[::1]:9/graphql"})
    void httpIsAcceptedForLoopbackHosts(String url) {
        assertThatCode(() -> registry(config(c -> c.setUrl(url))).close()).doesNotThrowAnyException();
    }

    @Test
    void aMissingUrlOrAuthenticationIsRefused() {
        assertThatThrownBy(() -> registry(config(c -> c.setUrl(null)))).hasMessageContaining("url is required");
        assertThatThrownBy(() -> registry(config(c -> c.setAuthentication(null))))
                .hasMessageContaining("authentication is required");
        assertThatThrownBy(() -> registry(config(c -> c.setAuthentication("oauth2"))))
                .hasMessageContaining("authentication must be none, basic or bearer");
    }

    @Test
    void credentialsMustMatchTheAuthentication() {
        assertThatThrownBy(() -> registry(config(c -> c.setAuthentication("basic"))))
                .hasMessageContaining("username is required");
        assertThatThrownBy(() -> registry(config(c -> {
                    c.setAuthentication("basic");
                    c.setUsername("u");
                })))
                .hasMessageContaining("password is required");
        assertThatThrownBy(() -> registry(config(c -> {
                    c.setAuthentication("basic");
                    c.setUsername("u:v");
                    c.setPassword("p");
                })))
                .hasMessageContaining("username must not contain ':'");
        assertThatThrownBy(() -> registry(config(c -> c.setAuthentication("bearer"))))
                .hasMessageContaining("token is required");
        assertThatThrownBy(() -> registry(config(c -> {
                    c.setAuthentication("bearer");
                    c.setToken("abc\ndef");
                })))
                .hasMessageContaining("token contains a character that is not allowed")
                .hasMessageNotContaining("abc");
        assertThatThrownBy(() -> registry(config(c -> c.setToken("t"))))
                .hasMessageContaining("token is not used by this authentication");
        assertThatThrownBy(() -> registry(config(c -> c.setPassword("p"))))
                .hasMessageContaining("username, password is not used by this authentication");
        assertThatThrownBy(() -> registry(config(c -> {
                    c.setAuthentication("bearer");
                    c.setToken("t");
                    c.setUsername("u");
                })))
                .hasMessageContaining("username, password is not used by this authentication");
    }

    @Test
    void fixedHeadersAreValidated() {
        for (String reserved :
                new String[] {"Authorization", "cookie", "Content-Type", "ACCEPT", "Host", "Proxy-Authorization"}) {
            assertThatThrownBy(() -> registry(config(c -> c.setHeaders(Map.of(reserved, "x")))))
                    .hasMessageContaining("headers: " + reserved)
                    .hasMessageContaining("cannot be configured");
        }
        assertThatThrownBy(() -> registry(config(c -> c.setHeaders(Map.of("Bad Name", "x")))))
                .hasMessageContaining("not a valid header name");
        assertThatThrownBy(() -> registry(config(c -> c.setHeaders(Map.of("X-Key", " ")))))
                .hasMessageContaining("the value of X-Key is blank");
        assertThatThrownBy(() -> registry(config(c -> c.setHeaders(Map.of("X-Key", "a\r\nInjected: 1")))))
                .hasMessageContaining("headers.X-Key contains a character that is not allowed")
                .hasMessageNotContaining("Injected");
        Map<String, String> withNull = new LinkedHashMap<>();
        withNull.put("X-Key", null);
        assertThatThrownBy(() -> registry(config(c -> c.setHeaders(withNull))))
                .hasMessageContaining("the value of X-Key is blank");
    }

    @Test
    void durationsAreBoundedAndConsistent() {
        assertThatThrownBy(() -> registry(config(c -> c.setConnectTimeout(Duration.ZERO))))
                .hasMessageContaining("connect-timeout must be a positive duration");
        assertThatThrownBy(() -> registry(config(c -> c.setRequestTimeout(Duration.ofSeconds(-1)))))
                .hasMessageContaining("request-timeout must be a positive duration");
        assertThatThrownBy(() -> registry(config(c -> c.setRequestTimeout(null))))
                .hasMessageContaining("request-timeout must be a positive duration");
        assertThatThrownBy(() -> registry(config(c -> c.setMaxCallDuration(Duration.ofMinutes(5)))))
                .hasMessageContaining("max-call-duration must not exceed PT4M");
        assertThatThrownBy(() -> registry(config(c -> {
                    c.setRequestTimeout(Duration.ofSeconds(60));
                    c.setMaxCallDuration(Duration.ofSeconds(59));
                })))
                .hasMessageContaining("max-call-duration must be at least request-timeout");
        assertThatThrownBy(() -> registry(config(c -> c.setRetryDelay(Duration.ZERO))))
                .hasMessageContaining("retry-delay must be a positive duration");
        assertThatThrownBy(() -> registry(config(c -> c.setMaxRetryWait(Duration.ofSeconds(-1)))))
                .hasMessageContaining("max-retry-wait must be a non-negative duration");
        assertThatThrownBy(() -> registry(
                        config(c -> c.setMaxRetryWait(Duration.ofMinutes(4).plusMillis(1)))))
                .hasMessageContaining("max-retry-wait must not exceed PT4M");
        // the exact boundaries are valid
        assertThatCode(() -> registry(config(c -> {
                            c.setMaxCallDuration(Duration.ofMinutes(4));
                            c.setRequestTimeout(Duration.ofMinutes(4));
                            c.setMaxRetryWait(Duration.ZERO);
                        }))
                        .close())
                .doesNotThrowAnyException();
    }

    @Test
    void maxRetriesIsBetween0And10() {
        assertThatThrownBy(() -> registry(config(c -> c.setMaxRetries(-1))))
                .hasMessageContaining("max-retries must be between 0 and 10, was -1");
        assertThatThrownBy(() -> registry(config(c -> c.setMaxRetries(11))))
                .hasMessageContaining("max-retries must be between 0 and 10, was 11");
        assertThatCode(() -> {
                    registry(config(c -> c.setMaxRetries(0))).close();
                    registry(config(c -> c.setMaxRetries(10))).close();
                })
                .doesNotThrowAnyException();
    }

    @Test
    void theStringVariableLimitIs1To4000() {
        for (int invalid : new int[] {-1, 0, 4001, Integer.MAX_VALUE}) {
            assertThatThrownBy(() -> registry(config(c -> c.setStringVariableLimit(invalid))))
                    .hasMessageContaining("string-variable-limit must be between 1 and 4000")
                    .hasMessageContaining("was " + invalid);
        }
        for (int valid : new int[] {1, 2000, 4000}) {
            try (GraphqlRegistry registry = registry(config(c -> c.setStringVariableLimit(valid)))) {
                assertThat(registry.endpoint("main").stringVariableLimit()).isEqualTo(valid);
            }
        }
    }

    @Test
    void endpointNamesAreValidatedAndTheDefaultMustExist() {
        for (String name : new String[] {"", " ", "-x", "a b", "a/b", "a".repeat(65)}) {
            assertThatThrownBy(() -> new GraphqlRegistry(Map.of(name, config(c -> {})), null))
                    .isInstanceOf(GraphqlException.class);
        }
        assertThatThrownBy(() -> new GraphqlRegistry(Map.of("a", config(c -> {})), "b"))
                .hasMessageContaining("The default GraphQL endpoint 'b' is not configured")
                .hasMessageContaining("[a]");
        Map<String, GraphqlEndpointConfig> withNull = new LinkedHashMap<>();
        withNull.put("a", null);
        assertThatThrownBy(() -> new GraphqlRegistry(withNull, null))
                .hasMessageContaining("GraphQL endpoint 'a' has no configuration");
    }

    @Test
    void endpointSelectionNeedsADefaultWhenThereAreSeveral() {
        Map<String, GraphqlEndpointConfig> two = new LinkedHashMap<>();
        two.put("a", config(c -> {}));
        two.put("b", config(c -> {}));
        try (GraphqlRegistry registry = new GraphqlRegistry(two, null)) {
            assertThatThrownBy(() -> registry.endpoint(null))
                    .hasMessageContaining("No 'endpoint' given and no default GraphQL endpoint configured")
                    .hasMessageContaining("[a, b]");
            assertThatThrownBy(() -> registry.endpoint("c"))
                    .hasMessageContaining("Unknown GraphQL endpoint")
                    .hasMessageContaining("[a, b]");
            assertThat(registry.endpoint("b").name()).isEqualTo("b");
            assertThat(registry.names()).containsExactly("a", "b");
        }
        try (GraphqlRegistry registry = new GraphqlRegistry(two, "b")) {
            assertThat(registry.endpoint(" ").name()).isEqualTo("b");
        }
    }

    @Test
    void theEndpointParameterMustBeText() {
        try (GraphqlRegistry registry = registry(config(c -> {}))) {
            assertThatThrownBy(() -> registry.execute(Map.of("endpoint", Map.of("a", "b"), "query", "{x}"), true))
                    .hasMessageContaining("parameter 'endpoint' must be text");
        }
    }

    @Test
    void secretsAreNotPartOfToString() {
        GraphqlEndpointConfig config = config(c -> {
            c.setAuthentication("basic");
            c.setUsername("integration-user");
            c.setPassword("hunter2-secret");
            c.setHeaders(Map.of("X-Api-Key", "key-secret-123"));
        });
        assertThat(config.toString())
                .contains("https://api.acme.example/graphql")
                .doesNotContain("hunter2-secret")
                .doesNotContain("key-secret-123")
                .doesNotContain("integration-user");
        GraphqlEndpointConfig bearer = config(c -> {
            c.setAuthentication("bearer");
            c.setToken("token-secret-456");
        });
        assertThat(bearer.toString()).doesNotContain("token-secret-456");
    }

    @Test
    void aLaterChangeOfTheCallersBeanDoesNotBypassValidation() {
        GraphqlEndpointConfig config = config(c -> c.setStringVariableLimit(100));
        try (GraphqlRegistry registry = registry(config)) {
            config.setStringVariableLimit(999_999);
            config.setUrl("http://evil.example/graphql");
            assertThat(registry.endpoint("main").stringVariableLimit()).isEqualTo(100);
        }
    }

    @Test
    void closeIsIdempotentAndLaterCallsFail() {
        GraphqlRegistry registry = registry(config(c -> {}));
        registry.close();
        registry.close();
        assertThatThrownBy(() -> registry.endpoint("main")).hasMessageContaining("registry is closed");
    }

    @Test
    void theRegistryCannotBeFoundOutsideACommand() {
        assertThatThrownBy(GraphqlRegistry::current)
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("must run inside a process engine command");
    }

    @Test
    void theSettersTrimAndNormaliseText() {
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl("  https://x.example/graphql ");
        config.setAuthentication(" BEARER ");
        config.setToken("  t ");
        config.setUsername("   ");
        assertThat(config.getUrl()).isEqualTo("https://x.example/graphql");
        assertThat(config.getAuthentication()).isEqualTo("bearer");
        assertThat(config.getToken()).isEqualTo("t");
        assertThat(config.getUsername()).isNull();
    }
}
