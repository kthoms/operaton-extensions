/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

/**
 * A HubSpot call cannot be made: invalid configuration, invalid call parameters, a credentials
 * problem or a transport failure. Messages never contain the access token or record data.
 */
public class HubSpotException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public HubSpotException(String message) {
        super(message);
    }

    public HubSpotException(String message, Throwable cause) {
        super(message, cause);
    }
}
