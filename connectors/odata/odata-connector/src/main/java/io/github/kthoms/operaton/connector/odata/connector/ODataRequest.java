/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code odata}: the parameters are documented in the README. */
public final class ODataRequest extends AbstractConnectorRequest<ODataResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    ODataRequest(ODataConnector connector) {
        super((Connector<ConnectorRequest<ODataResponse>>) (Connector) connector);
    }
}
