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
package io.github.kthoms.operaton.connector.cassandra.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.cassandra.CassandraConnectionProperties;
import io.github.kthoms.operaton.connector.cassandra.CassandraConnectorException;
import io.github.kthoms.operaton.connector.cassandra.CassandraConnectorPlugin;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Binding and wiring only; nothing here connects to a server (every case fails or binds before connecting). */
class CassandraConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.cassandra.";

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CassandraConnectorProperties.class)
    static class PropertiesOnly {}

    private final ApplicationContextRunner binding =
            new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CassandraConnectorAutoConfiguration.class));

    @Test
    void bindsEveryConnectionPropertyWithItsKebabCaseName() {
        binding.withPropertyValues(
                        P + "enabled=true",
                        P + "connections.default.contact-points=db1.example.org:9042,db2.example.org",
                        P + "connections.default.local-datacenter=dc1",
                        P + "connections.default.keyspace=events",
                        P + "connections.default.username=app",
                        P + "connections.default.password=throwaway",
                        P + "connections.default.tls=true",
                        P + "connections.default.tls-ca-file=/etc/cassandra/ca.pem",
                        P + "connections.default.tls-allow-invalid-hostnames=true",
                        P + "connections.default.allow-insecure-transport=true",
                        P + "connections.default.connect-timeout=7s",
                        P + "connections.default.default-consistency-level=LOCAL_QUORUM",
                        P + "connections.default.default-max-rows=50",
                        P + "connections.default.max-rows-limit=75",
                        P + "connections.default.default-timeout=5s",
                        P + "connections.default.max-batch-statements=25",
                        P + "connections.shared.bean-name=appSession")
                .run(context -> {
                    CassandraConnectorProperties properties = context.getBean(CassandraConnectorProperties.class);
                    assertThat(properties.isEnabled()).isTrue();
                    assertThat(properties.getConnections()).containsOnlyKeys("default", "shared");
                    CassandraConnectionProperties connection =
                            properties.getConnections().get("default");
                    assertThat(connection.getContactPoints())
                            .containsExactly("db1.example.org:9042", "db2.example.org");
                    assertThat(connection.getLocalDatacenter()).isEqualTo("dc1");
                    assertThat(connection.getKeyspace()).isEqualTo("events");
                    assertThat(connection.getUsername()).isEqualTo("app");
                    assertThat(connection.getPassword()).isEqualTo("throwaway");
                    assertThat(connection.isTls()).isTrue();
                    assertThat(connection.getTlsCaFile()).isEqualTo("/etc/cassandra/ca.pem");
                    assertThat(connection.isTlsAllowInvalidHostnames()).isTrue();
                    assertThat(connection.isAllowInsecureTransport()).isTrue();
                    assertThat(connection.getConnectTimeout()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(connection.getDefaultConsistencyLevel()).isEqualTo("LOCAL_QUORUM");
                    assertThat(connection.getDefaultMaxRows()).isEqualTo(50);
                    assertThat(connection.getMaxRowsLimit()).isEqualTo(75);
                    assertThat(connection.getDefaultTimeout()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(connection.getMaxBatchStatements()).isEqualTo(25);
                    assertThat(properties.getConnections().get("shared").getBeanName())
                            .isEqualTo("appSession");
                });
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        binding.withPropertyValues(P + "connections.default.contact-points=localhost")
                .run(context -> {
                    CassandraConnectionProperties connection = context.getBean(CassandraConnectorProperties.class)
                            .getConnections()
                            .get("default");
                    assertThat(context.getBean(CassandraConnectorProperties.class)
                                    .isEnabled())
                            .isTrue();
                    assertThat(connection.isTls()).isFalse();
                    assertThat(connection.isTlsAllowInvalidHostnames()).isFalse();
                    assertThat(connection.isAllowInsecureTransport()).isFalse();
                    assertThat(connection.getDefaultMaxRows()).isEqualTo(1000);
                    assertThat(connection.getMaxRowsLimit()).isEqualTo(10_000);
                    assertThat(connection.getMaxBatchStatements()).isEqualTo(100);
                    assertThat(connection.getDefaultTimeout()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(connection.getConnectTimeout()).isNull();
                    assertThat(connection.getDefaultConsistencyLevel()).isNull();
                    assertThat(connection.getContactPoints()).isEqualTo(List.of("localhost"));
                });
    }

    @Test
    void refusesToStartWhenTheNamedSessionBeanIsMissing() {
        runner.withPropertyValues(P + "connections.shared.bean-name=nope").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasStackTraceContaining(CassandraConnectorException.class.getName())
                    .hasStackTraceContaining("no CqlSession bean named 'nope'");
        });
    }

    @Test
    void refusesToStartForInvalidSettings() {
        runner.withPropertyValues(P + "connections.bad.contact-points=localhost")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("local-datacenter is required");
                });
        runner.withPropertyValues(
                        P + "connections.bad.contact-points=localhost",
                        P + "connections.bad.local-datacenter=dc1",
                        P + "connections.bad.default-max-rows=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("default-max-rows must be at least 1");
                });
        runner.withPropertyValues(P + "connections.bad.local-datacenter=dc1").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("contact-points are required");
        });
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(CassandraConnectorPlugin.class);
            assertThat(context).doesNotHaveBean(CassandraConnectorProperties.class);
        });
    }

    @Test
    void registersThePluginForTheOperatonStarterWhenNoConnectionIsConfigured() {
        runner.run(context -> assertThat(context).hasSingleBean(CassandraConnectorPlugin.class));
    }
}
