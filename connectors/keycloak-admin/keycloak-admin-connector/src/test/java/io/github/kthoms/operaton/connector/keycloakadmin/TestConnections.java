/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

/** Factory methods for {@code operaton.cfg.xml}: the connections to the test Keycloak, started on first use. */
public final class TestConnections {

    private TestConnections() {}

    /** The provisioning client of the test realm. */
    public static KeycloakAdminConnectionConfig staff() {
        return KeycloakServer.connection();
    }

    /** The client that may only view users. */
    public static KeycloakAdminConnectionConfig readonly() {
        return KeycloakServer.readonlyConnection();
    }
}
