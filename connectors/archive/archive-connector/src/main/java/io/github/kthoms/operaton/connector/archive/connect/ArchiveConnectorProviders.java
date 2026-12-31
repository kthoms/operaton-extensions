/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.connect;

import io.github.kthoms.operaton.connector.archive.operation.ArchiveOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code archive-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class ArchiveConnectorProviders {

    private ArchiveConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final ArchiveOperation operation;

        Base(ArchiveOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new ArchiveConnector(operation);
        }
    }

    /** {@code archive-create}. */
    public static class Create extends Base {
        public Create() {
            super(ArchiveOperation.CREATE);
        }
    }

    /** {@code archive-extract}. */
    public static class Extract extends Base {
        public Extract() {
            super(ArchiveOperation.EXTRACT);
        }
    }

    /** {@code archive-list}. */
    public static class List extends Base {
        public List() {
            super(ArchiveOperation.LIST);
        }
    }
}
