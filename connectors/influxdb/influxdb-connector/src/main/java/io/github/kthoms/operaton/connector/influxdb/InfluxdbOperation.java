/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

/** The operations of the connector; each is an Operaton Connect connector id. */
public enum InfluxdbOperation {
    /** Writes points: {@code influxdb-write}. */
    WRITE("influxdb-write"),
    /** Runs a Flux query: {@code influxdb-query}. */
    QUERY("influxdb-query"),
    /** Deletes by predicate and time range: {@code influxdb-delete}. */
    DELETE("influxdb-delete");

    private final String connectorId;

    InfluxdbOperation(String connectorId) {
        this.connectorId = connectorId;
    }

    /** The connector id used in {@code operaton:connectorId}. */
    public String connectorId() {
        return connectorId;
    }
}
