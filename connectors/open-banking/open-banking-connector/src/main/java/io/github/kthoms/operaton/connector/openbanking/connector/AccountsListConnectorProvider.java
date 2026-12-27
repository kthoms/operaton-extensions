/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.connector;

import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code open-banking-accounts-list} with the Connect SPI. */
public final class AccountsListConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return OpenBankingAction.ACCOUNTS_LIST.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new OpenBankingConnector(OpenBankingAction.ACCOUNTS_LIST);
    }
}
