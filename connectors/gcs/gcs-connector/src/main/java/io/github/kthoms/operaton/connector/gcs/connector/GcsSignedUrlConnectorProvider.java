/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.connector;

import io.github.kthoms.operaton.connector.gcs.internal.GcsAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code gcs-signed-url} with the Connect SPI. */
public final class GcsSignedUrlConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GcsAction.SIGNED_URL.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GcsConnector(GcsAction.SIGNED_URL);
    }
}
