/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch.connect;

import io.github.kthoms.operaton.connector.opensearch.OpenSearchOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code opensearch-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class OpenSearchConnectorProviders {

    private OpenSearchConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final OpenSearchOperation operation;

        Base(OpenSearchOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new OpenSearchConnector(operation);
        }
    }

    public static class Index extends Base {
        public Index() {
            super(OpenSearchOperation.INDEX);
        }
    }

    public static class Get extends Base {
        public Get() {
            super(OpenSearchOperation.GET);
        }
    }

    public static class Update extends Base {
        public Update() {
            super(OpenSearchOperation.UPDATE);
        }
    }

    public static class Delete extends Base {
        public Delete() {
            super(OpenSearchOperation.DELETE);
        }
    }

    public static class Search extends Base {
        public Search() {
            super(OpenSearchOperation.SEARCH);
        }
    }

    public static class Bulk extends Base {
        public Bulk() {
            super(OpenSearchOperation.BULK);
        }
    }
}
