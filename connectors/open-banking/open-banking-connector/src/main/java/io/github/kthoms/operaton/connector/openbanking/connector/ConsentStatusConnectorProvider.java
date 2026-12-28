/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.connector;

import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code open-banking-consent-status} with the Connect SPI. */
public final class ConsentStatusConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return OpenBankingAction.CONSENT_STATUS.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new OpenBankingConnector(OpenBankingAction.CONSENT_STATUS);
    }
}
