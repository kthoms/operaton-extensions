/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchClientRegistry;
import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectionProperties;
import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectorException;
import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectorPlugin;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Binding and wiring only; nothing here connects to a server. */
class ElasticsearchConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.elasticsearch.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ElasticsearchConnectorAutoConfiguration.class));

    @Test
    void buildsConnectionsFromProperties() {
        runner.withPropertyValues(
                        P + "connections.default.uris=http://localhost:9200,http://localhost:9201",
                        P + "connections.default.default-index=orders",
                        P + "connections.default.refresh=wait_for",
                        P + "connections.default.default-size=25",
                        P + "connections.default.max-size=100",
                        P + "connections.default.request-timeout=5s",
                        P + "connections.archive.uris=http://localhost:9300",
                        P + "connections.archive.username=u",
                        P + "connections.archive.password=p",
                        P + "connections.keyed.uris=http://localhost:9400",
                        P + "connections.keyed.api-key=VnVhQ2ZHY0JDZGJrUW0tZTVhT3g6dWkybHAyYXhUTm1zeWFrdzl0dk5udw==")
                .run(context -> {
                    assertThat(context).hasSingleBean(ElasticsearchConnectorPlugin.class);
                    ElasticsearchClientRegistry registry = context.getBean(ElasticsearchClientRegistry.class);
                    assertThat(registry.names()).containsExactly("default", "archive", "keyed");
                    assertThat(registry.connection("default").defaultIndex()).isEqualTo("orders");
                    assertThat(registry.connection("default").refresh()).isEqualTo("wait_for");
                    assertThat(registry.connection("default").defaultSize()).isEqualTo(25);
                    assertThat(registry.connection("default").maxSize()).isEqualTo(100);
                    assertThat(registry.connection("archive").defaultIndex()).isNull();
                });
    }

    @Test
    void bindsDurationsAndTlsSettingsWithKebabCaseNames() {
        // bound with the Binder alone: the registry would need the stores to exist
        java.util.Map<String, Object> source = new java.util.LinkedHashMap<>();
        source.put(P + "connections.default.uris", "https://localhost:9200");
        source.put(P + "connections.default.connect-timeout", "2s");
        source.put(P + "connections.default.request-timeout", "1m");
        source.put(P + "connections.default.insecure-skip-verify", "true");
        source.put(P + "connections.default.trust-store", "/etc/ca.p12");
        source.put(P + "connections.default.trust-store-password", "pw");
        source.put(P + "connections.default.trust-store-type", "JKS");
        source.put(P + "connections.default.key-store", "/etc/client.p12");
        source.put(P + "connections.default.key-store-password", "kpw");
        source.put(P + "connections.default.key-store-type", "JKS");

        ElasticsearchConnectionProperties bound = new org.springframework.boot.context.properties.bind.Binder(
                        new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(source))
                .bind("operaton.extensions.connector.elasticsearch", ElasticsearchConnectorProperties.class)
                .get()
                .getConnections()
                .get("default");

        assertThat(bound.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(bound.getRequestTimeout()).isEqualTo(Duration.ofMinutes(1));
        assertThat(bound.isInsecureSkipVerify()).isTrue();
        assertThat(bound.getTrustStore()).isEqualTo("/etc/ca.p12");
        assertThat(bound.getTrustStorePassword()).isEqualTo("pw");
        assertThat(bound.getTrustStoreType()).isEqualTo("JKS");
        assertThat(bound.getKeyStore()).isEqualTo("/etc/client.p12");
        assertThat(bound.getKeyStorePassword()).isEqualTo("kpw");
        assertThat(bound.getKeyStoreType()).isEqualTo("JKS");
    }

    @Test
    void anInvalidConnectionFailsTheStartup() {
        runner.withPropertyValues(P + "connections.default.uris=not-a-uri").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(ElasticsearchConnectorException.class);
            assertThat(rootMessage(context.getStartupFailure())).contains("invalid URI");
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
        runner.withPropertyValues(P + "enabled=false", P + "connections.default.uris=http://localhost:9200")
                .run(context -> assertThat(context).doesNotHaveBean(ElasticsearchConnectorPlugin.class));
    }

    @Test
    void aRegistryBeanOfTheApplicationWins() {
        runner.withUserConfiguration(OwnRegistry.class).run(context -> {
            assertThat(context).hasSingleBean(ElasticsearchClientRegistry.class);
            assertThat(context.getBean(ElasticsearchClientRegistry.class).names())
                    .containsExactly("mine");
        });
    }

    @Test
    void withoutConnectionsTheRegistryIsEmptyAndCallsFail() {
        runner.run(context -> {
            ElasticsearchClientRegistry registry = context.getBean(ElasticsearchClientRegistry.class);
            assertThat(registry.names()).isEmpty();
            assertThatThrownBy(() -> registry.connection(null)).hasMessageContaining("No Elasticsearch connections");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnRegistry {
        @Bean
        ElasticsearchClientRegistry registry() {
            ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
            p.setUris(java.util.List.of("http://localhost:9200"));
            return new ElasticsearchClientRegistry(java.util.Map.of("mine", p));
        }
    }
}
