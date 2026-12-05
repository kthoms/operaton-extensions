/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mongodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Settings are validated when the registry is built; nothing here connects to a server. */
class MongoClientRegistryTest {

    private static MongoConnectionProperties props(Consumer<MongoConnectionProperties> customizer) {
        MongoConnectionProperties p = new MongoConnectionProperties();
        p.setUri("mongodb://localhost:27999/shop");
        customizer.accept(p);
        return p;
    }

    private static void assertInvalid(Consumer<MongoConnectionProperties> customizer, String message) {
        assertThatThrownBy(() -> new MongoClientRegistry(Map.of("c", props(customizer)), Map.of()))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("'c'")
                .hasMessageContaining(message);
    }

    @Test
    void takesTheDatabaseFromTheUriOrTheProperty() {
        try (MongoClientRegistry fromUri = new MongoClientRegistry(Map.of("default", props(p -> {})), Map.of());
                MongoClientRegistry explicit =
                        new MongoClientRegistry(Map.of("default", props(p -> p.setDatabase("other"))), Map.of())) {
            assertThat(fromUri.connection(null).database()).isEqualTo("shop");
            assertThat(explicit.connection("default").database()).isEqualTo("other");
            assertThat(fromUri.connection(null).defaultMaxDocuments()).isEqualTo(1000);
            assertThat(fromUri.connection(null).defaultTimeout()).isEqualTo(Duration.ofSeconds(30));
        }
    }

    @Test
    void refusesInvalidSettings() {
        assertInvalid(p -> p.setUri("http://nope"), "invalid uri");
        assertInvalid(p -> p.setUri(" "), "a uri is required");
        assertInvalid(p -> p.setUsername("app"), "username and password must be given together");
        assertInvalid(p -> p.setPassword("x"), "username and password must be given together");
        assertInvalid(p -> p.setAuthSource("admin"), "auth-source without credentials");
        assertInvalid(p -> p.setDefaultMaxDocuments(-1), "default-max-documents");
        assertInvalid(p -> p.setDefaultTimeout(Duration.ofSeconds(-1)), "default-timeout");
        assertInvalid(p -> p.setMaxPoolSize(0), "max-pool-size");
        assertInvalid(
                p -> {
                    p.setMaxPoolSize(2);
                    p.setMinPoolSize(5);
                },
                "min-pool-size exceeds");
        assertInvalid(p -> p.setTlsCaFile("/nonexistent/ca.pem"), "cannot read tls-ca-file");
    }

    @Test
    void readsTheAuthSourceOptionOfTheUri() {
        assertThat(MongoClientRegistry.authSourceOf("mongodb://h/db?authSource=admin"))
                .isEqualTo("admin");
        assertThat(MongoClientRegistry.authSourceOf("mongodb://h/db?tls=true&AUTHSOURCE=a%20b&x=1"))
                .isEqualTo("a b");
        assertThat(MongoClientRegistry.authSourceOf("mongodb://h/db?tls=true")).isNull();
        assertThat(MongoClientRegistry.authSourceOf("mongodb://h/db")).isNull();
    }

    @Test
    void refusesCredentialsInTheUriAndInTheProperties() {
        assertInvalid(
                p -> {
                    p.setUri("mongodb://u:p@localhost/shop");
                    p.setUsername("app");
                    p.setPassword("secret");
                },
                "credentials are in the uri and in username/password");
    }

    @Test
    void tlsOptionsNeedTlsToBeOn() {
        assertInvalid(
                p -> {
                    p.setTls(false);
                    p.setTlsAllowInvalidHostnames(true);
                },
                "need TLS");
    }

    @Test
    void aNameNeedsAUriOrAClientButNotBoth() {
        assertThatThrownBy(() -> new MongoClientRegistry(Map.of("c", new MongoConnectionProperties()), Map.of()))
                .hasMessageContaining("a uri is required");
        try (var client = com.mongodb.client.MongoClients.create("mongodb://localhost:27999")) {
            assertThatThrownBy(() -> new MongoClientRegistry(Map.of("c", props(p -> {})), Map.of("c", client)))
                    .hasMessageContaining("either a uri or a client");
            MongoClientRegistry registry = new MongoClientRegistry(Map.of(), Map.of("c", client));
            assertThat(registry.connection("c").client()).isSameAs(client);
            assertThat(registry.connection("c").database()).isNull();
            registry.close();
            assertThat(registry.connection("c").client()).isSameAs(client);
        }
    }

    @Test
    void settingsThatWouldConfigureABorrowedClientAreRejectedNotIgnored() {
        Map<String, Consumer<MongoConnectionProperties>> settings = new java.util.LinkedHashMap<>();
        settings.put("tls", p -> p.setTls(true));
        settings.put("username", p -> p.setUsername("app"));
        settings.put("password", p -> p.setPassword("x"));
        settings.put("auth-source", p -> p.setAuthSource("admin"));
        settings.put("tls-ca-file", p -> p.setTlsCaFile("/ca.pem"));
        settings.put("tls-allow-invalid-hostnames", p -> p.setTlsAllowInvalidHostnames(true));
        settings.put("max-pool-size", p -> p.setMaxPoolSize(3));
        settings.put("min-pool-size", p -> p.setMinPoolSize(1));
        settings.put("connect-timeout", p -> p.setConnectTimeout(Duration.ofSeconds(1)));
        settings.put("socket-timeout", p -> p.setSocketTimeout(Duration.ofSeconds(1)));
        settings.put("server-selection-timeout", p -> p.setServerSelectionTimeout(Duration.ofSeconds(1)));
        settings.put("application-name", p -> p.setApplicationName("x"));
        try (var client = com.mongodb.client.MongoClients.create("mongodb://localhost:27999")) {
            for (Map.Entry<String, Consumer<MongoConnectionProperties>> setting : settings.entrySet()) {
                MongoConnectionProperties p = new MongoConnectionProperties();
                setting.getValue().accept(p);
                assertThatThrownBy(() -> new MongoClientRegistry(Map.of("c", p), Map.of("c", client)))
                        .isInstanceOf(MongoConnectorException.class)
                        .hasMessageContaining("'c'")
                        .hasMessageContaining(setting.getKey());
            }
            // database, defaults and the policy flags are not client settings
            MongoConnectionProperties ok = new MongoConnectionProperties();
            ok.setDatabase("shop");
            ok.setAllowServerSideJavaScript(true);
            try (MongoClientRegistry registry = new MongoClientRegistry(Map.of("c", ok), Map.of("c", client))) {
                assertThat(registry.connection("c").allowServerSideJavaScript()).isTrue();
                assertThat(registry.connection("c").allowWriteStages()).isFalse();
            }
        }
    }

    @Test
    void javaScriptAndWriteStagesAreOffByDefault() {
        try (MongoClientRegistry registry = new MongoClientRegistry(Map.of("a", props(p -> {})), Map.of())) {
            assertThat(registry.connection("a").allowServerSideJavaScript()).isFalse();
            assertThat(registry.connection("a").allowWriteStages()).isFalse();
        }
    }

    @Test
    void anUnknownConnectionNamesTheConfiguredOnes() {
        try (MongoClientRegistry registry = new MongoClientRegistry(Map.of("a", props(p -> {})), Map.of())) {
            assertThatThrownBy(() -> registry.connection("b"))
                    .hasMessageContaining("No MongoDB connection named 'b'")
                    .hasMessageContaining("[a]");
            assertThatThrownBy(() -> registry.connection(null)).hasMessageContaining("'default'");
        }
    }

    @Test
    void credentialsNeverAppearInToStringOrInAnUnreachableServerFailure() {
        MongoConnectionProperties p = props(x -> {
            x.setUri("mongodb://uriuser:uri-secret@localhost:1/shop?directConnection=true");
            x.setServerSelectionTimeout(Duration.ofMillis(300));
        });
        assertThat(p.toString()).doesNotContain("uri-secret").doesNotContain("uriuser");
        MongoConnectionProperties withPassword = new MongoConnectionProperties();
        withPassword.setPassword("prop-secret");
        assertThat(withPassword.toString()).doesNotContain("prop-secret");

        try (MongoClientRegistry registry = new MongoClientRegistry(Map.of("default", p), Map.of())) {
            assertThatThrownBy(() -> new MongoOperations(registry)
                            .execute(
                                    MongoOperation.COUNT,
                                    Map.of("collection", "c"),
                                    MongoParameters.resolver(Map.of())))
                    .isInstanceOf(MongoConnectorException.class)
                    .hasMessageContaining("mongodb-count on connection 'default'")
                    .satisfies(e -> {
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            assertThat(String.valueOf(t.getMessage())).doesNotContain("uri-secret");
                        }
                    });
        }
    }
}
