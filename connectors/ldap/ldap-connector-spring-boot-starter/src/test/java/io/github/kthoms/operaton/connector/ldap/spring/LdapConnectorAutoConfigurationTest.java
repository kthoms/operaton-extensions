/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import io.github.kthoms.operaton.connector.ldap.LdapConnectionRegistry;
import io.github.kthoms.operaton.connector.ldap.LdapConnectorException;
import io.github.kthoms.operaton.connector.ldap.LdapConnectorPlugin;
import io.github.kthoms.operaton.connector.ldap.LdapOperations;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class LdapConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.ldap.";

    static InMemoryDirectoryServer server;

    @BeforeAll
    static void startServer() throws Exception {
        InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig("dc=test,dc=org");
        config.addAdditionalBindCredentials("cn=svc,dc=test,dc=org", "svc-secret");
        server = new InMemoryDirectoryServer(config);
        server.startListening();
    }

    @AfterAll
    static void stopServer() {
        server.shutDown(true);
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(LdapConnectorAutoConfiguration.class));

    @Test
    void buildsConnectionsFromProperties() {
        runner.withPropertyValues(
                        P + "connections.default.url=ldap://localhost:" + server.getListenPort(),
                        P + "connections.default.bind-dn=cn=svc,dc=test,dc=org",
                        P + "connections.default.bind-password=svc-secret",
                        P + "connections.default.base-dn=dc=test,dc=org",
                        P + "connections.default.max-connections=3",
                        P + "connections.default.default-size-limit=50",
                        P + "connections.default.response-timeout=5s")
                .run(context -> {
                    assertThat(context).hasSingleBean(LdapConnectorPlugin.class);
                    LdapConnectionRegistry registry = context.getBean(LdapConnectionRegistry.class);
                    assertThat(registry.names()).containsExactly("default");
                    assertThat(registry.settings("default").getBaseDn()).isEqualTo("dc=test,dc=org");
                    assertThat(registry.settings("default").getMaxConnections()).isEqualTo(3);
                    assertThat(registry.settings("default").getDefaultSizeLimit())
                            .isEqualTo(50);
                    assertThat(registry.settings("default").getResponseTimeout())
                            .isEqualTo(Duration.ofSeconds(5));
                });
    }

    @Test
    void invalidSettingsStopTheContext() {
        runner.withPropertyValues(P + "connections.default.url=http://nowhere").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(LdapConnectorException.class)
                    .hasRootCauseMessage("Connection 'default': the url must start with ldap:// or ldaps://");
        });
    }

    @Test
    void anUnreachableDirectoryStopsTheContext() {
        runner.withPropertyValues(P + "connections.default.url=ldap://localhost:1")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(java.io.IOException.class);
                });
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(LdapConnectorPlugin.class);
            assertThat(context).doesNotHaveBean(LdapConnectionRegistry.class);
        });
    }

    @Test
    void withoutConnectionsTheRegistryIsEmptyAndACallFails() {
        runner.run(context -> {
            LdapConnectionRegistry registry = context.getBean(LdapConnectionRegistry.class);
            assertThat(registry.names()).isEmpty();
            assertThatThrownBy(() -> new LdapOperations(registry)
                            .execute(LdapOperations.Operation.SEARCH, java.util.Map.of("filter", "(uid=x)")))
                    .isInstanceOf(LdapConnectorException.class)
                    .hasMessageContaining("Unknown LDAP connection 'default'");
        });
    }
}
