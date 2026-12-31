/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

/**
 * A Keycloak Admin call cannot be made: invalid configuration, invalid call parameters, a refused
 * token request or a transport failure. Messages never contain the client secret, an access token or
 * user data such as user names and email addresses.
 */
public class KeycloakAdminException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public KeycloakAdminException(String message) {
        super(message);
    }

    public KeycloakAdminException(String message, Throwable cause) {
        super(message, cause);
    }
}
