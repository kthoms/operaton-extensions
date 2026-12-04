/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.aillm.connect;

import io.github.kthoms.operaton.connector.aillm.LlmOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code llm-extract} connector with Connect (ServiceLoader). */
public class LlmExtractConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return LlmOperation.EXTRACT.connectorId();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new LlmConnector(LlmOperation.EXTRACT);
    }
}
