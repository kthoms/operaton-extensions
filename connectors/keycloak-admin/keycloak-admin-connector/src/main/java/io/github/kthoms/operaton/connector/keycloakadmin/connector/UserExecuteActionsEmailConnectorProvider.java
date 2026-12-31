/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.connector;

import io.github.kthoms.operaton.connector.keycloakadmin.internal.KeycloakAdminAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code keycloak-admin-user-execute-actions-email} with the Connect SPI. */
public final class UserExecuteActionsEmailConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new KeycloakAdminConnector(KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL);
    }
}
