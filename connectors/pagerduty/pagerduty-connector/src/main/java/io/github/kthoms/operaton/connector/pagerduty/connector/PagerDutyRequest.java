/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code pagerduty}: the parameters are documented in the README. */
public final class PagerDutyRequest extends AbstractConnectorRequest<PagerDutyResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    PagerDutyRequest(PagerDutyConnector connector) {
        super((Connector<ConnectorRequest<PagerDutyResponse>>) (Connector) connector);
    }
}
