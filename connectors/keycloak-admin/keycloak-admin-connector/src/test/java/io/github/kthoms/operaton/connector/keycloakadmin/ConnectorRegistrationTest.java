/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.keycloakadmin.delegate.AbstractKeycloakAdminDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.internal.KeycloakAdminAction;
import java.util.Arrays;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/**
 * Class-level invariants: every operation of {@link KeycloakAdminAction} is a registered connector and has a
 * delegate, and no other id or delegate exists.
 */
class ConnectorRegistrationTest {

    @Test
    void everyActionHasExactlyOneRegisteredConnectorProvider() {
        Set<String> registered = StreamSupport.stream(
                        ServiceLoader.load(org.operaton.connect.spi.ConnectorProvider.class)
                                .spliterator(),
                        false)
                .map(org.operaton.connect.spi.ConnectorProvider::getConnectorId)
                .filter(id -> id.startsWith("keycloak-admin-"))
                .collect(Collectors.toSet());
        Set<String> actions = Arrays.stream(KeycloakAdminAction.values())
                .map(KeycloakAdminAction::id)
                .collect(Collectors.toSet());

        assertThat(registered).isEqualTo(actions);
        assertThat(actions).hasSize(13).allMatch(id -> id.matches("keycloak-admin-user(-[a-z]+)+"));
    }

    @Test
    void everyActionHasADelegateNamedAfterIt() throws ClassNotFoundException {
        for (KeycloakAdminAction action : KeycloakAdminAction.values()) {
            String name = Arrays.stream(
                            action.id().substring("keycloak-admin-".length()).split("-"))
                    .map(part -> Character.toUpperCase(part.charAt(0)) + part.substring(1))
                    .collect(Collectors.joining());
            Class<?> delegate =
                    Class.forName("io.github.kthoms.operaton.connector.keycloakadmin.delegate." + name + "Delegate");
            assertThat(AbstractKeycloakAdminDelegate.class).isAssignableFrom(delegate);
        }
    }

    @Test
    void onlyOperationsWhoseRepeatDiffersAreMarkedAsRepeatingTheirEffect() {
        assertThat(Arrays.stream(KeycloakAdminAction.values()).filter(KeycloakAdminAction::repeatsEffect))
                .containsExactlyInAnyOrder(
                        KeycloakAdminAction.USER_CREATE,
                        KeycloakAdminAction.USER_DELETE,
                        KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL);
    }
}
