/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code amqp-publish}; the parameters are listed in {@link PublishAction}. */
public class AmqpPublishRequest extends AbstractConnectorRequest<AmqpPublishResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    AmqpPublishRequest(AmqpPublishConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public AmqpPublishRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public AmqpPublishRequest exchange(String exchange) {
        return with(PublishAction.EXCHANGE, exchange);
    }

    public AmqpPublishRequest routingKey(String routingKey) {
        return with(PublishAction.ROUTING_KEY, routingKey);
    }

    public AmqpPublishRequest body(Object body) {
        return with(PublishAction.BODY, body);
    }

    public AmqpPublishRequest headers(Map<String, ?> headers) {
        return with(PublishAction.HEADERS, headers);
    }
}
