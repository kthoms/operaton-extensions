/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a {@code keycloak-admin-*} connector: the parameters are documented in the README. */
public final class KeycloakAdminRequest extends AbstractConnectorRequest<KeycloakAdminResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    KeycloakAdminRequest(KeycloakAdminConnector connector) {
        super((Connector<ConnectorRequest<KeycloakAdminResponse>>) (Connector) connector);
    }
}
