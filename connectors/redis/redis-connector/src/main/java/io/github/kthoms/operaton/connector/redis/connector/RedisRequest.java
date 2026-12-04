/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connector;

import io.github.kthoms.operaton.connector.redis.operation.RedisAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code redis}; the parameters are listed in {@link RedisAction}. */
public class RedisRequest extends AbstractConnectorRequest<RedisResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    RedisRequest(RedisConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public RedisRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public RedisRequest operation(String operation) {
        return with(RedisAction.OPERATION, operation);
    }

    public RedisRequest key(String key) {
        return with(RedisAction.KEY, key);
    }

    public RedisRequest value(Object value) {
        return with(RedisAction.VALUE, value);
    }
}
