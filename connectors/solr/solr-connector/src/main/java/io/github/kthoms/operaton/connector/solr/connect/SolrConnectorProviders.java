/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.connect;

import io.github.kthoms.operaton.connector.solr.SolrOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code solr-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class SolrConnectorProviders {

    private SolrConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final SolrOperation operation;

        Base(SolrOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new SolrConnector(operation);
        }
    }

    /** Provides {@code solr-add}. */
    public static class Add extends Base {
        public Add() {
            super(SolrOperation.ADD);
        }
    }

    /** Provides {@code solr-atomic-update}. */
    public static class AtomicUpdate extends Base {
        public AtomicUpdate() {
            super(SolrOperation.ATOMIC_UPDATE);
        }
    }

    /** Provides {@code solr-delete}. */
    public static class Delete extends Base {
        public Delete() {
            super(SolrOperation.DELETE);
        }
    }

    /** Provides {@code solr-query}. */
    public static class Query extends Base {
        public Query() {
            super(SolrOperation.QUERY);
        }
    }
}
