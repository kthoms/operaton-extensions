/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.connector;

import io.github.kthoms.operaton.connector.einvoice.operation.EInvoiceAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code einvoice}; the parameters are listed in {@link EInvoiceAction}. */
public class EInvoiceRequest extends AbstractConnectorRequest<EInvoiceResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    EInvoiceRequest(EInvoiceConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public EInvoiceRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public EInvoiceRequest operation(String operation) {
        return with(EInvoiceAction.OPERATION, operation);
    }
}
