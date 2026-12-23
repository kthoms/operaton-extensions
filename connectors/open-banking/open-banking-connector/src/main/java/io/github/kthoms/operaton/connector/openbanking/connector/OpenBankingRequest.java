/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of an Open Banking connector: the parameters are documented in the README. */
public final class OpenBankingRequest extends AbstractConnectorRequest<OpenBankingResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    OpenBankingRequest(OpenBankingConnector connector) {
        super((Connector<ConnectorRequest<OpenBankingResponse>>) (Connector) connector);
    }
}
