/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** The Connect SPI providers, one per connector id; listed in {@code META-INF/services}. */
public final class JwtConnectorProviders {

    private JwtConnectorProviders() {}

    private abstract static class Base implements ConnectorProvider {
        private final String operation;

        Base(String operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return JwtConnector.ID_PREFIX + operation;
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new JwtConnector(operation);
        }
    }

    /** Registers {@code jwt-sign}. */
    public static final class Sign extends Base {
        public Sign() {
            super("sign");
        }
    }

    /** Registers {@code jwt-verify}. */
    public static final class Verify extends Base {
        public Verify() {
            super("verify");
        }
    }

    /** Registers {@code jwt-encrypt}. */
    public static final class Encrypt extends Base {
        public Encrypt() {
            super("encrypt");
        }
    }

    /** Registers {@code jwt-decrypt}. */
    public static final class Decrypt extends Base {
        public Decrypt() {
            super("decrypt");
        }
    }

    /** Registers {@code jwt-decode}. */
    public static final class Decode extends Base {
        public Decode() {
            super("decode");
        }
    }
}
