/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.connect;

import io.github.kthoms.operaton.connector.couchdb.CouchDbOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code couchdb-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class CouchDbConnectorProviders {

    private CouchDbConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final CouchDbOperation operation;

        Base(CouchDbOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new CouchDbConnector(operation);
        }
    }

    /** Provider of {@code couchdb-get}. */
    public static class Get extends Base {
        public Get() {
            super(CouchDbOperation.GET);
        }
    }

    /** Provider of {@code couchdb-put}. */
    public static class Put extends Base {
        public Put() {
            super(CouchDbOperation.PUT);
        }
    }

    /** Provider of {@code couchdb-delete}. */
    public static class Delete extends Base {
        public Delete() {
            super(CouchDbOperation.DELETE);
        }
    }

    /** Provider of {@code couchdb-bulk}. */
    public static class Bulk extends Base {
        public Bulk() {
            super(CouchDbOperation.BULK);
        }
    }

    /** Provider of {@code couchdb-find}. */
    public static class Find extends Base {
        public Find() {
            super(CouchDbOperation.FIND);
        }
    }

    /** Provider of {@code couchdb-view}. */
    public static class View extends Base {
        public View() {
            super(CouchDbOperation.VIEW);
        }
    }
}
