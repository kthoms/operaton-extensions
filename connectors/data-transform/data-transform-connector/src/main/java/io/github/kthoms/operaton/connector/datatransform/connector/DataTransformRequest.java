/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.connector;

import io.github.kthoms.operaton.connector.datatransform.operation.DataTransformAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code data-transform}; the parameters are listed in {@link DataTransformAction}. */
public class DataTransformRequest extends AbstractConnectorRequest<DataTransformResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    DataTransformRequest(DataTransformConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public DataTransformRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public DataTransformRequest operation(String operation) {
        return with(DataTransformAction.OPERATION, operation);
    }
}
