/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

/**
 * The Keycloak Admin REST API answered with an error status (after the bounded retries), or a lookup
 * the operation needs (a user by user name, a group by path, a role or a client) found nothing. Carries
 * the HTTP status and Keycloak's error text. The exception message names the call, the status and
 * Keycloak's text only when it is a short plain sentence ("User exists with same username"): Keycloak's
 * texts can quote user data, and exception messages end up in the engine database as incident messages.
 * The full text is available through {@link #getDetail()} for code that catches the exception.
 */
public class KeycloakAdminApiException extends KeycloakAdminException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String detail;

    /**
     * @param status the HTTP status (404 for a lookup that found nothing)
     * @param detail Keycloak's error text, or {@code null}
     */
    public KeycloakAdminApiException(String message, int status, String detail) {
        super(message);
        this.status = status;
        this.detail = detail;
    }

    /** The HTTP status of the answer; 404 for a lookup that found nothing. */
    public int getStatus() {
        return status;
    }

    /** Keycloak's error text ({@code errorMessage}, {@code error_description} or {@code error}), or {@code null}. */
    public String getDetail() {
        return detail;
    }

    /**
     * The short name that selects this failure in the {@code bpmnErrorOn} parameter: {@code BAD_REQUEST}
     * (400), {@code NOT_FOUND} (404) or {@code CONFLICT} (409); {@code null} for every other status, which
     * describes the credentials, the permissions of the service account or Keycloak itself and is never
     * turned into a BPMN error.
     */
    public String errorKind() {
        return switch (status) {
            case 400 -> "BAD_REQUEST";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            default -> null;
        };
    }

    /** The BPMN error code of this failure ({@code KEYCLOAK_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "KEYCLOAK_" + kind;
    }
}
