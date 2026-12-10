/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.connector;

import io.github.kthoms.operaton.connector.awslambda.internal.LambdaInvokeAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code lambda-invoke} with the Connect SPI. */
public final class LambdaInvokeConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return LambdaInvokeAction.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new LambdaConnector();
    }
}
