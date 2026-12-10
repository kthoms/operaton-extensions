/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code servicenow}: the parameters are documented in the README. */
public final class ServiceNowRequest extends AbstractConnectorRequest<ServiceNowResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    ServiceNowRequest(ServiceNowConnector connector) {
        super((Connector<ConnectorRequest<ServiceNowResponse>>) (Connector) connector);
    }
}
