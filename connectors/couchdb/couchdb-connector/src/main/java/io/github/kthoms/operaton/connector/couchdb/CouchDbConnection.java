/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.couchdb.internal.RestClient;

/**
 * One validated, ready CouchDB connection: the REST client and the defaults of the calls. Credentials are not exposed.
 * Thread-safe.
 */
public final class CouchDbConnection {

    private final String name;
    private final String defaultDatabase;
    private final int defaultLimit;
    private final int maxLimit;
    private final int stringVariableLimit;
    private final RestClient rest;

    CouchDbConnection(String name, CouchDbConnectionProperties p, ObjectMapper json) {
        this.name = name;
        this.maxLimit = p.getMaxLimit();
        if (maxLimit < 1 || maxLimit > CouchDbConnectionProperties.MAX_LIMIT_BOUND) {
            throw new CouchDbConnectorException("Connection '" + name + "': max-limit must be between 1 and "
                    + CouchDbConnectionProperties.MAX_LIMIT_BOUND + ", but is " + maxLimit);
        }
        this.defaultLimit = p.getDefaultLimit();
        if (defaultLimit < 1 || defaultLimit > maxLimit) {
            throw new CouchDbConnectorException("Connection '" + name + "': default-limit must be between 1 and "
                    + "max-limit (" + maxLimit + "), but is " + defaultLimit);
        }
        this.stringVariableLimit = p.getStringVariableLimit();
        if (stringVariableLimit < 1 || stringVariableLimit > CouchDbConnectionProperties.MAX_STRING_VARIABLE_LIMIT) {
            throw new CouchDbConnectorException("Connection '" + name + "': string-variable-limit must be between 1"
                    + " and " + CouchDbConnectionProperties.MAX_STRING_VARIABLE_LIMIT + ", but is "
                    + stringVariableLimit
                    + " (the engine stores a string variable in ACT_RU_VARIABLE.TEXT_: 2000 characters on Oracle,"
                    + " 4000 on the other databases)");
        }
        String database = p.getDefaultDatabase();
        if (database == null || database.isBlank()) {
            this.defaultDatabase = null;
        } else {
            try {
                this.defaultDatabase = CouchDbNames.database(database.trim());
            } catch (CouchDbConnectorException e) {
                throw new CouchDbConnectorException(
                        "Connection '" + name + "': default-database: " + e.getMessage(), e);
            }
        }
        this.rest = new RestClient(name, p, json);
    }

    public String name() {
        return name;
    }

    /** The database used when a call gives none, or {@code null}. */
    public String defaultDatabase() {
        return defaultDatabase;
    }

    /** The longest text output stored as a string variable (string-variable-limit). */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    public int defaultLimit() {
        return defaultLimit;
    }

    public int maxLimit() {
        return maxLimit;
    }

    public RestClient rest() {
        return rest;
    }

    @Override
    public String toString() {
        return "CouchDbConnection[" + name + "]";
    }
}
