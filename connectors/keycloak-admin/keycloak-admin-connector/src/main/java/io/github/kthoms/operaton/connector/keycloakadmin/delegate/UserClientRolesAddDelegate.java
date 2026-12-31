/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.delegate;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminRegistry;
import io.github.kthoms.operaton.connector.keycloakadmin.internal.KeycloakAdminAction;

/** Runs {@code keycloak-admin-user-client-roles-add}. Parameters and results: see {@link AbstractKeycloakAdminDelegate} and the README. */
public class UserClientRolesAddDelegate extends AbstractKeycloakAdminDelegate {

    /** Finds the connections through the engine that runs the task. */
    public UserClientRolesAddDelegate() {
        super(KeycloakAdminAction.USER_CLIENT_ROLES_ADD, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public UserClientRolesAddDelegate(KeycloakAdminRegistry registry) {
        super(KeycloakAdminAction.USER_CLIENT_ROLES_ADD, registry);
    }
}
