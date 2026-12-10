/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code spreadsheet}. Response parameters, usable in output parameter mappings: {@code operation}; for
 * {@code READ} {@code rows}, {@code rowCount}, {@code headers} and, for XLSX, {@code sheet}; for {@code WRITE}
 * {@code document} (a file value), {@code rowCount} and {@code size}. See
 * {@link io.github.kthoms.operaton.connector.spreadsheet.operation.SpreadsheetAction}.
 */
public class SpreadsheetResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public SpreadsheetResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
