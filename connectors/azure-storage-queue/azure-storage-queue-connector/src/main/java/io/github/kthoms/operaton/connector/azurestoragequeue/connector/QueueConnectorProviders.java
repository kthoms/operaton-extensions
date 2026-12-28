/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** The Connect SPI providers of the four connectors; each is listed in {@code META-INF/services}. */
public final class QueueConnectorProviders {

    private QueueConnectorProviders() {}

    /** Registers {@code azure-storage-queue-send}. */
    public static class Send implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return Operation.SEND.id();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new QueueConnector(Operation.SEND);
        }
    }

    /** Registers {@code azure-storage-queue-receive}. */
    public static class Receive implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return Operation.RECEIVE.id();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new QueueConnector(Operation.RECEIVE);
        }
    }

    /** Registers {@code azure-storage-queue-peek}. */
    public static class Peek implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return Operation.PEEK.id();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new QueueConnector(Operation.PEEK);
        }
    }

    /** Registers {@code azure-storage-queue-delete}. */
    public static class Delete implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return Operation.DELETE.id();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new QueueConnector(Operation.DELETE);
        }
    }
}
