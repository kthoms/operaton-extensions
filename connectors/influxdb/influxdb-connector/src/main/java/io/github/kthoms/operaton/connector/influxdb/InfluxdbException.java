/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

/**
 * An InfluxDB call cannot be made or failed: invalid configuration, invalid call parameters, a
 * transport failure or an error answer. Messages never contain the token, the data of a call or a
 * body that InfluxDB sent (those land in the engine history).
 */
public class InfluxdbException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InfluxdbException(String message) {
        super(message);
    }

    public InfluxdbException(String message, Throwable cause) {
        super(message, cause);
    }
}
