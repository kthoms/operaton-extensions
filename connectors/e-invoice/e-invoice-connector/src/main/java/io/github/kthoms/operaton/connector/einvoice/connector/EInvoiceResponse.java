/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code e-invoice}. Response parameters, usable in output parameter mappings: {@code operation};
 * {@code PARSE}: {@code invoice}, {@code format}, {@code syntax}, {@code profile}, {@code lineCount}, {@code xml};
 * {@code VALIDATE}: {@code valid}, {@code errorCount}, {@code warningCount}, {@code findings}, {@code format},
 * {@code profile}, {@code syntax}, {@code lineCount}; {@code CREATE_XML} and {@code CREATE_PDF}: {@code document} (a
 * file value), {@code size}, {@code profile}, {@code invoice}, {@code findings}, {@code errorCount},
 * {@code warningCount} and for {@code CREATE_PDF} {@code xml}. See
 * {@link io.github.kthoms.operaton.connector.einvoice.operation.EInvoiceAction}.
 */
public class EInvoiceResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public EInvoiceResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
