/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its connection from environment variables and
 * is named in {@code bpm-platform.xml} with no properties.
 */
public class EnvKeycloakAdminPlugin extends KeycloakAdminPlugin {

    public EnvKeycloakAdminPlugin() {
        this(System::getenv);
    }

    EnvKeycloakAdminPlugin(UnaryOperator<String> env) {
        KeycloakAdminConnectionConfig config = new KeycloakAdminConnectionConfig();
        config.setServerUrl(env.apply("KEYCLOAK_URL"));
        config.setRealm(env.apply("KEYCLOAK_REALM"));
        config.setClientId(env.apply("KEYCLOAK_CLIENT_ID"));
        config.setClientSecret(env.apply("KEYCLOAK_CLIENT_SECRET"));
        setConnections(Map.of("default", config));
    }
}
