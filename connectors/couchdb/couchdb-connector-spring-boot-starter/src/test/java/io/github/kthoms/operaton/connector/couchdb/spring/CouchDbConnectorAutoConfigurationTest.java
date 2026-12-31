/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.couchdb.CouchDbClientRegistry;
import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectionProperties;
import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectorException;
import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectorPlugin;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Binding and wiring only; nothing here connects to a server. */
class CouchDbConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.couchdb.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CouchDbConnectorAutoConfiguration.class));

    @Test
    void buildsConnectionsFromProperties() {
        runner.withPropertyValues(
                        P + "connections.default.url=http://localhost:5984",
                        P + "connections.default.default-database=inspections",
                        P + "connections.default.default-limit=10",
                        P + "connections.default.max-limit=100",
                        P + "connections.default.request-timeout=5s",
                        P + "connections.archive.url=https://couch.example.org:6984",
                        P + "connections.archive.username=u",
                        P + "connections.archive.password=p")
                .run(context -> {
                    assertThat(context).hasSingleBean(CouchDbConnectorPlugin.class);
                    CouchDbClientRegistry registry = context.getBean(CouchDbClientRegistry.class);
                    assertThat(registry.names()).containsExactly("default", "archive");
                    assertThat(registry.connection("default").defaultDatabase()).isEqualTo("inspections");
                    assertThat(registry.connection("default").defaultLimit()).isEqualTo(10);
                    assertThat(registry.connection("default").maxLimit()).isEqualTo(100);
                    assertThat(registry.connection("archive").defaultDatabase()).isNull();
                    assertThat(registry.connection("archive").defaultLimit()).isEqualTo(25);
                });
    }

    @Test
    void bindsEveryConnectionSettingWithKebabCaseNames() {
        // bound with the Binder alone: the registry would need the stores to exist
        Map<String, Object> source = new LinkedHashMap<>();
        source.put(P + "connections.default.url", "https://localhost:6984");
        source.put(P + "connections.default.username", "app");
        source.put(P + "connections.default.password", "pw");
        source.put(P + "connections.default.default-database", "inspections");
        source.put(P + "connections.default.default-limit", "7");
        source.put(P + "connections.default.max-limit", "70");
        source.put(P + "connections.default.connect-timeout", "2s");
        source.put(P + "connections.default.request-timeout", "1m");
        source.put(P + "connections.default.max-response-bytes", "65536");
        source.put(P + "connections.default.string-variable-limit", "4000");
        source.put(P + "connections.default.insecure-skip-verify", "true");
        source.put(P + "connections.default.allow-insecure-http", "true");
        source.put(P + "connections.default.trust-store", "/etc/ca.p12");
        source.put(P + "connections.default.trust-store-password", "tpw");
        source.put(P + "connections.default.trust-store-type", "JKS");
        source.put(P + "connections.default.key-store", "/etc/client.p12");
        source.put(P + "connections.default.key-store-password", "kpw");
        source.put(P + "connections.default.key-store-type", "JKS");

        CouchDbConnectionProperties bound = new Binder(new MapConfigurationPropertySource(source))
                .bind("operaton.extensions.connector.couchdb", CouchDbConnectorProperties.class)
                .get()
                .getConnections()
                .get("default");

        assertThat(bound.getUrl()).isEqualTo("https://localhost:6984");
        assertThat(bound.getUsername()).isEqualTo("app");
        assertThat(bound.getPassword()).isEqualTo("pw");
        assertThat(bound.getDefaultDatabase()).isEqualTo("inspections");
        assertThat(bound.getDefaultLimit()).isEqualTo(7);
        assertThat(bound.getMaxLimit()).isEqualTo(70);
        assertThat(bound.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(bound.getRequestTimeout()).isEqualTo(Duration.ofMinutes(1));
        assertThat(bound.getMaxResponseBytes()).isEqualTo(65_536L);
        assertThat(bound.getStringVariableLimit()).isEqualTo(4000);
        assertThat(bound.isInsecureSkipVerify()).isTrue();
        assertThat(bound.isAllowInsecureHttp()).isTrue();
        assertThat(bound.getTrustStore()).isEqualTo("/etc/ca.p12");
        assertThat(bound.getTrustStorePassword()).isEqualTo("tpw");
        assertThat(bound.getTrustStoreType()).isEqualTo("JKS");
        assertThat(bound.getKeyStore()).isEqualTo("/etc/client.p12");
        assertThat(bound.getKeyStorePassword()).isEqualTo("kpw");
        assertThat(bound.getKeyStoreType()).isEqualTo("JKS");
    }

    @Test
    void anInvalidConnectionFailsTheStartup() {
        runner.withPropertyValues(P + "connections.default.url=couch:5984").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(CouchDbConnectorException.class);
            assertThat(rootMessage(context.getStartupFailure())).contains("invalid url");
        });
    }

    @Test
    void aStringVariableLimitOutOfRangeFailsTheStartupNamingTheProperty() {
        runner.withPropertyValues(
                        P + "connections.default.url=http://localhost:5984",
                        P + "connections.default.string-variable-limit=4001")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure()))
                            .contains("Connection 'default': string-variable-limit must be between 1 and 4000");
                });
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage();
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(P + "enabled=false", P + "connections.default.url=http://localhost:5984")
                .run(context -> assertThat(context)
                        .doesNotHaveBean(CouchDbConnectorPlugin.class)
                        .doesNotHaveBean(CouchDbClientRegistry.class));
    }

    @Test
    void aRegistryBeanOfTheApplicationWins() {
        runner.withUserConfiguration(OwnRegistry.class).run(context -> {
            assertThat(context).hasSingleBean(CouchDbClientRegistry.class);
            assertThat(context.getBean(CouchDbClientRegistry.class).names()).containsExactly("mine");
        });
    }

    @Test
    void withoutConnectionsTheRegistryIsEmptyAndCallsFail() {
        runner.run(context -> {
            CouchDbClientRegistry registry = context.getBean(CouchDbClientRegistry.class);
            assertThat(registry.names()).isEmpty();
            assertThatThrownBy(() -> registry.connection(null)).hasMessageContaining("No CouchDB connections");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnRegistry {
        @Bean
        CouchDbClientRegistry registry() {
            CouchDbConnectionProperties p = new CouchDbConnectionProperties();
            p.setUrl("http://localhost:5984");
            return new CouchDbClientRegistry(Map.of("mine", p));
        }
    }
}
