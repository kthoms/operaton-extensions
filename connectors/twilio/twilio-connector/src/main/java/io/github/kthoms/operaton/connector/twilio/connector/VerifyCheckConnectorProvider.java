/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.connector;

import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code twilio-verify-check} with the Connect SPI. */
public final class VerifyCheckConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return TwilioAction.VERIFY_CHECK.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new TwilioConnector(TwilioAction.VERIFY_CHECK);
    }
}
