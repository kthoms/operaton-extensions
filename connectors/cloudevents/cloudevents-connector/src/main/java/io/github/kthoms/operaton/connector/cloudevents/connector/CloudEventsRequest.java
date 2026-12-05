/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.connector;

import io.github.kthoms.operaton.connector.cloudevents.outbound.EmitAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code cloudevents}; the parameters are listed in {@link EmitAction}. */
public class CloudEventsRequest extends AbstractConnectorRequest<CloudEventsResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    CloudEventsRequest(CloudEventsConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public CloudEventsRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    /** Sets the event type. */
    public CloudEventsRequest type(String type) {
        return with(EmitAction.TYPE, type);
    }

    /** Sets the event data. */
    public CloudEventsRequest data(Object data) {
        return with(EmitAction.DATA, data);
    }
}
