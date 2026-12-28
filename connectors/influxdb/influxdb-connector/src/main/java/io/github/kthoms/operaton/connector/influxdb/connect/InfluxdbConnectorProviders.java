/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.connect;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** The {@link ConnectorProvider}s of the three connectors, listed in {@code META-INF/services}. */
public final class InfluxdbConnectorProviders {

    private InfluxdbConnectorProviders() {}

    /** Registers connector {@code influxdb-write}. */
    public static final class Write extends AbstractProvider {
        public Write() {
            super(InfluxdbOperation.WRITE);
        }
    }

    /** Registers connector {@code influxdb-query}. */
    public static final class Query extends AbstractProvider {
        public Query() {
            super(InfluxdbOperation.QUERY);
        }
    }

    /** Registers connector {@code influxdb-delete}. */
    public static final class Delete extends AbstractProvider {
        public Delete() {
            super(InfluxdbOperation.DELETE);
        }
    }

    /** The shared behaviour of the providers. */
    abstract static class AbstractProvider implements ConnectorProvider {

        private final InfluxdbOperation operation;

        AbstractProvider(InfluxdbOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new InfluxdbConnector(operation);
        }
    }
}
