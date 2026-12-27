/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import com.unboundid.ldap.sdk.LDAPException;

/**
 * A failed LDAP operation or invalid connector configuration or input. The message names the operation, the result code
 * and the server's diagnostic message; it never contains passwords. Unchecked so it reaches the engine and creates an
 * incident.
 */
public class LdapConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final Integer resultCode;

    public LdapConnectorException(String message) {
        super(message);
        this.resultCode = null;
    }

    public LdapConnectorException(String message, Throwable cause) {
        super(message, cause);
        this.resultCode = null;
    }

    private LdapConnectorException(String message, LDAPException cause) {
        super(message, cause);
        this.resultCode = cause.getResultCode().intValue();
    }

    /** Wraps a failure reported by the directory, with the context of what was attempted. */
    public static LdapConnectorException of(String attempted, LDAPException cause) {
        StringBuilder message = new StringBuilder("LDAP ")
                .append(attempted)
                .append(" failed: ")
                .append(cause.getResultCode().getName())
                .append(" (")
                .append(cause.getResultCode().intValue())
                .append(')');
        if (cause.getDiagnosticMessage() != null) {
            message.append(": ").append(cause.getDiagnosticMessage());
        } else if (cause.getMessage() != null) {
            message.append(": ").append(cause.getMessage());
        }
        if (cause.getMatchedDN() != null) {
            message.append(" (matched DN: ").append(cause.getMatchedDN()).append(')');
        }
        return new LdapConnectorException(message.toString(), cause);
    }

    /**
     * The LDAP result code number (RFC 4511, for example 32 for noSuchObject, 68 for entryAlreadyExists), or
     * {@code null} if no directory reply caused the failure.
     */
    public Integer getResultCode() {
        return resultCode;
    }
}
