/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.connect;

import io.github.kthoms.operaton.connector.vault.VaultOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code vault-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class VaultConnectorProviders {

    private VaultConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final VaultOperation operation;

        Base(VaultOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new VaultConnector(operation);
        }
    }

    /** {@code vault-encrypt}. */
    public static class Encrypt extends Base {
        public Encrypt() {
            super(VaultOperation.ENCRYPT);
        }
    }

    /** {@code vault-decrypt}. */
    public static class Decrypt extends Base {
        public Decrypt() {
            super(VaultOperation.DECRYPT);
        }
    }

    /** {@code vault-rewrap}. */
    public static class Rewrap extends Base {
        public Rewrap() {
            super(VaultOperation.REWRAP);
        }
    }

    /** {@code vault-sign}. */
    public static class Sign extends Base {
        public Sign() {
            super(VaultOperation.SIGN);
        }
    }

    /** {@code vault-verify}. */
    public static class Verify extends Base {
        public Verify() {
            super(VaultOperation.VERIFY);
        }
    }

    /** {@code vault-hmac}. */
    public static class Hmac extends Base {
        public Hmac() {
            super(VaultOperation.HMAC);
        }
    }

    /** {@code vault-kv-read}. */
    public static class KvRead extends Base {
        public KvRead() {
            super(VaultOperation.KV_READ);
        }
    }

    /** {@code vault-kv-write}. */
    public static class KvWrite extends Base {
        public KvWrite() {
            super(VaultOperation.KV_WRITE);
        }
    }

    /** {@code vault-kv-delete}. */
    public static class KvDelete extends Base {
        public KvDelete() {
            super(VaultOperation.KV_DELETE);
        }
    }
}
