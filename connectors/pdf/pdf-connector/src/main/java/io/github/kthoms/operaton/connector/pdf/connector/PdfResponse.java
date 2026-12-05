/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code pdf}. Response parameters, usable in output parameter mappings: {@code operation}; for
 * {@code GENERATE} and {@code MERGE} {@code document} (a file value), {@code pages} and {@code size}; for
 * {@code EXTRACT_TEXT} {@code text} and {@code pages}. See {@link io.github.kthoms.operaton.connector.pdf.operation.PdfAction}.
 */
public class PdfResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public PdfResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
