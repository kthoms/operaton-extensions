/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/**
 * Request of {@code pulsar-produce}: the parameters are listed in
 * {@link io.github.kthoms.operaton.connector.pulsar.producer.ProduceAction}; additionally {@code serviceUrl} and
 * {@code clientProperties} select a client for this call when none is configured on the engine.
 */
public class PulsarProduceRequest extends AbstractConnectorRequest<PulsarProduceResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    PulsarProduceRequest(PulsarProduceConnector connector) {
        super((Connector) connector);
    }

    /** A request whose parameters can be set fluently; for use from Java. */
    public PulsarProduceRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public PulsarProduceRequest topic(String topic) {
        return with("topic", topic);
    }

    public PulsarProduceRequest key(String key) {
        return with("key", key);
    }

    public PulsarProduceRequest value(Object value) {
        return with("value", value);
    }

    public PulsarProduceRequest properties(Map<String, ?> properties) {
        return with("properties", properties);
    }
}
