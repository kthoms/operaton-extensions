/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code edi}. Response parameters, usable in output parameter mappings: {@code operation}; for
 * {@code PARSE} {@code interchange} (a single interchange), {@code interchanges}, {@code transactionCount},
 * {@code valid}, {@code errors} and more; for {@code WRITE} and {@code ACKNOWLEDGE} {@code document} (a file value)
 * and {@code size}. See {@link io.github.kthoms.operaton.connector.edi.operation.EdiAction}.
 */
public class EdiResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public EdiResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
