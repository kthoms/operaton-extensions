/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.connect;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** Response of the vector store connectors: the output parameters, see {@link io.github.kthoms.operaton.connector.vectorstore.VectorStoreOperation}. */
public class VectorStoreConnectorResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public VectorStoreConnectorResponse(Map<String, Object> outputs) {
        this.outputs = new LinkedHashMap<>(outputs);
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
