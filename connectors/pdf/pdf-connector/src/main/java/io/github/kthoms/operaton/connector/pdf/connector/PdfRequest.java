/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.connector;

import io.github.kthoms.operaton.connector.pdf.operation.PdfAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code pdf}; the parameters are listed in {@link PdfAction}. */
public class PdfRequest extends AbstractConnectorRequest<PdfResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    PdfRequest(PdfConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public PdfRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public PdfRequest operation(String operation) {
        return with(PdfAction.OPERATION, operation);
    }
}
