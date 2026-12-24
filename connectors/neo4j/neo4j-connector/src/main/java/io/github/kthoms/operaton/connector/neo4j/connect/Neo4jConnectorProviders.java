/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.connect;

import io.github.kthoms.operaton.connector.neo4j.Neo4jOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code neo4j-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class Neo4jConnectorProviders {

    private Neo4jConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final Neo4jOperation operation;

        Base(Neo4jOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new Neo4jConnector(operation);
        }
    }

    public static class Query extends Base {
        public Query() {
            super(Neo4jOperation.QUERY);
        }
    }

    public static class Write extends Base {
        public Write() {
            super(Neo4jOperation.WRITE);
        }
    }

    public static class Value extends Base {
        public Value() {
            super(Neo4jOperation.VALUE);
        }
    }
}
