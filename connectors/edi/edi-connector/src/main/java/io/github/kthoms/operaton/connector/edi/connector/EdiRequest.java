/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.connector;

import io.github.kthoms.operaton.connector.edi.operation.EdiAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code edi}; the parameters are listed in {@link EdiAction}. */
public class EdiRequest extends AbstractConnectorRequest<EdiResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    EdiRequest(EdiConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public EdiRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public EdiRequest operation(String operation) {
        return with(EdiAction.OPERATION, operation);
    }
}
