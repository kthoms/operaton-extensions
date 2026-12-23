/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.connect;

import java.util.Objects;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/**
 * Provides an Operaton {@link Connector} that runs the CIB seven connector with the same id.
 *
 * <p>Operaton's connector registry reads one provider per connector id from the service files, so a provider serves
 * exactly one id. The bridge ships one subclass per connector of the CIB seven Community Hub ({@link
 * MailSendConnectorProvider}, {@link MailPollConnectorProvider}, {@link MailDeleteConnectorProvider}); a CIB seven
 * connector from elsewhere needs a one-line subclass and a line in {@code
 * META-INF/services/org.operaton.connect.spi.ConnectorProvider}.
 *
 * <p>The CIB seven connector is looked up when Operaton's registry builds the connector, not when it runs. A provider
 * whose CIB seven connector is not on the class path still registers its id (a provider cannot skip itself, and
 * failing here would break every connector of the engine); the connector then fails each use with a message naming
 * the id.
 */
public abstract class ForeignConnectorProvider implements ConnectorProvider {

    private final String connectorId;

    /** @param connectorId the connector id, identical on the CIB seven and the Operaton side */
    protected ForeignConnectorProvider(String connectorId) {
        this.connectorId = Objects.requireNonNull(connectorId, "connectorId");
    }

    @Override
    public String getConnectorId() {
        return connectorId;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ForeignConnector(connectorId, org.cibseven.connect.Connectors.getConnector(connectorId));
    }
}
