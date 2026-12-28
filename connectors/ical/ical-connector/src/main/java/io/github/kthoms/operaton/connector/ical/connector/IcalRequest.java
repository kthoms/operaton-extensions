/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.connector;

import io.github.kthoms.operaton.connector.ical.operation.IcalAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code ical}; the parameters are listed in {@link IcalAction}. */
public class IcalRequest extends AbstractConnectorRequest<IcalResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    IcalRequest(IcalConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public IcalRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public IcalRequest operation(String operation) {
        return with(IcalAction.OPERATION, operation);
    }
}
