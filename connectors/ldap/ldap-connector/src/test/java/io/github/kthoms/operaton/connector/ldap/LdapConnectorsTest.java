/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Looking up the registry outside an engine command. Operaton 2.0 and 2.1 return {@code null} from
 * {@code Context.getProcessEngineConfiguration()} there, Operaton 2.2 throws {@link IllegalStateException}; both must
 * end in the shared registry or a clear {@link LdapConnectorException}.
 */
class LdapConnectorsTest {

    private LdapConnectionRegistry registry;

    @AfterEach
    void cleanUp() {
        if (registry != null) {
            LdapConnectors.clearShared(registry);
            registry.close();
        }
    }

    @Test
    void outsideACommandWithoutASharedRegistryTheFailureNamesTheProblem() {
        assertThatThrownBy(LdapConnectors::current)
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("outside a process engine command and no shared registry set");
    }

    @Test
    void outsideACommandTheSharedRegistryIsUsed() {
        try (InMemoryDirectory directory = new InMemoryDirectory()) {
            registry = new LdapConnectionRegistry(Map.of("default", directory.properties()));
            LdapConnectors.setShared(registry);

            assertThat(LdapConnectors.current()).isSameAs(registry);
            assertThat(LdapOperations.current()
                            .execute(LdapOperations.Operation.SEARCH, Map.of("filter", "(uid=alice)")))
                    .containsEntry("entryCount", 1);
        }
    }

    @Test
    void clearSharedOnlyClearsTheRegistryItIsGiven() {
        try (InMemoryDirectory directory = new InMemoryDirectory();
                LdapConnectionRegistry other = new LdapConnectionRegistry(Map.of("default", directory.properties()))) {
            registry = new LdapConnectionRegistry(Map.of("default", directory.properties()));
            LdapConnectors.setShared(registry);

            LdapConnectors.clearShared(other);
            assertThat(LdapConnectors.current()).isSameAs(registry);

            LdapConnectors.clearShared(registry);
            assertThatThrownBy(LdapConnectors::current).isInstanceOf(LdapConnectorException.class);
        }
    }
}
