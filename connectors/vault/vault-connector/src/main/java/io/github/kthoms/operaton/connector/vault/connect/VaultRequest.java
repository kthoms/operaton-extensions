/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.connect;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a {@code vault-*} connector: the inputs are documented in the README. */
public final class VaultRequest extends AbstractConnectorRequest<VaultResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    VaultRequest(VaultConnector connector) {
        super((Connector<ConnectorRequest<VaultResponse>>) (Connector) connector);
    }
}
