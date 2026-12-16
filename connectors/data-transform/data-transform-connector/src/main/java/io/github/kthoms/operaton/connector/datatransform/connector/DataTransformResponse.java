/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code data-transform}. Response parameters, usable in output parameter mappings: {@code operation},
 * {@code result}, {@code found} and {@code size}. See
 * {@link io.github.kthoms.operaton.connector.datatransform.operation.DataTransformAction}. A text result longer than
 * the string variable limit cannot be stored as a string variable: use the {@code resultVariable} parameter, or the
 * delegate, for results that can be long.
 */
public class DataTransformResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public DataTransformResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
