/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.delegate;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminRegistry;
import io.github.kthoms.operaton.connector.keycloakadmin.internal.KeycloakAdminAction;

/** Runs {@code keycloak-admin-user-groups-remove}. Parameters and results: see {@link AbstractKeycloakAdminDelegate} and the README. */
public class UserGroupsRemoveDelegate extends AbstractKeycloakAdminDelegate {

    /** Finds the connections through the engine that runs the task. */
    public UserGroupsRemoveDelegate() {
        super(KeycloakAdminAction.USER_GROUPS_REMOVE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public UserGroupsRemoveDelegate(KeycloakAdminRegistry registry) {
        super(KeycloakAdminAction.USER_GROUPS_REMOVE, registry);
    }
}
