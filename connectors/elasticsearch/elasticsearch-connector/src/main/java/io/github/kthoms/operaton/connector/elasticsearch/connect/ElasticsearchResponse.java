/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.connect;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of an {@code elasticsearch-*} connector. The output parameters depend on the operation, see
 * {@link io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchOperation#outputs()}.
 */
public class ElasticsearchResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    ElasticsearchResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
