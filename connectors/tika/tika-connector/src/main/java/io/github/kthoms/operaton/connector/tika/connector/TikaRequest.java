/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.connector;

import io.github.kthoms.operaton.connector.tika.operation.TikaAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code tika}; the parameters are listed in {@link TikaAction}. */
public class TikaRequest extends AbstractConnectorRequest<TikaResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    TikaRequest(TikaConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public TikaRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public TikaRequest operation(String operation) {
        return with(TikaAction.OPERATION, operation);
    }
}
