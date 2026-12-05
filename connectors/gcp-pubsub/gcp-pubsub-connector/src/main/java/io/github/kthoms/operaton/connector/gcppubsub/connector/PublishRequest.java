/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of the {@code pubsub-publish} connector: the parameters are those of {@code PubSubPublishAction}. */
public final class PublishRequest extends AbstractConnectorRequest<PublishResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    PublishRequest(PublishConnector connector) {
        super((Connector<ConnectorRequest<PublishResponse>>) (Connector) connector);
    }
}
