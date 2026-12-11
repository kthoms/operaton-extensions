/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.connect;

import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code elasticsearch-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class ElasticsearchConnectorProviders {

    private ElasticsearchConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final ElasticsearchOperation operation;

        Base(ElasticsearchOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new ElasticsearchConnector(operation);
        }
    }

    public static class Index extends Base {
        public Index() {
            super(ElasticsearchOperation.INDEX);
        }
    }

    public static class Get extends Base {
        public Get() {
            super(ElasticsearchOperation.GET);
        }
    }

    public static class Update extends Base {
        public Update() {
            super(ElasticsearchOperation.UPDATE);
        }
    }

    public static class Delete extends Base {
        public Delete() {
            super(ElasticsearchOperation.DELETE);
        }
    }

    public static class Search extends Base {
        public Search() {
            super(ElasticsearchOperation.SEARCH);
        }
    }

    public static class Bulk extends Base {
        public Bulk() {
            super(ElasticsearchOperation.BULK);
        }
    }
}
