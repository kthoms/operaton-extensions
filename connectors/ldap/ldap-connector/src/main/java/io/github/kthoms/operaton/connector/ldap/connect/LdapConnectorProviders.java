/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.connect;

import io.github.kthoms.operaton.connector.ldap.LdapOperations.Operation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/**
 * Registers the {@code ldap-*} connectors with the Operaton Connect {@code ServiceLoader}; one nested provider per
 * connector id, listed in {@code META-INF/services/org.operaton.connect.spi.ConnectorProvider}.
 */
public final class LdapConnectorProviders {

    private LdapConnectorProviders() {}

    abstract static class Provider implements ConnectorProvider {

        private final Operation operation;

        Provider(Operation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new LdapConnector(operation);
        }
    }

    /** {@code ldap-search}. */
    public static class Search extends Provider {
        public Search() {
            super(Operation.SEARCH);
        }
    }

    /** {@code ldap-read}. */
    public static class Read extends Provider {
        public Read() {
            super(Operation.READ);
        }
    }

    /** {@code ldap-add}. */
    public static class Add extends Provider {
        public Add() {
            super(Operation.ADD);
        }
    }

    /** {@code ldap-modify}. */
    public static class Modify extends Provider {
        public Modify() {
            super(Operation.MODIFY);
        }
    }

    /** {@code ldap-delete}. */
    public static class Delete extends Provider {
        public Delete() {
            super(Operation.DELETE);
        }
    }

    /** {@code ldap-authenticate}. */
    public static class Authenticate extends Provider {
        public Authenticate() {
            super(Operation.AUTHENTICATE);
        }
    }
}
