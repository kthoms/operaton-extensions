/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of the {@code lambda-invoke} connector: the parameters are documented in the README. */
public final class LambdaRequest extends AbstractConnectorRequest<LambdaResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    LambdaRequest(LambdaConnector connector) {
        super((Connector<ConnectorRequest<LambdaResponse>>) (Connector) connector);
    }
}
