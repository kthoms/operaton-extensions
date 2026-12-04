/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.connect;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** Response of the {@code a2a} connector: the output parameters, see {@link io.github.kthoms.operaton.connector.a2a.A2aOperation}. */
public class A2aConnectorResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public A2aConnectorResponse(Map<String, Object> outputs) {
        this.outputs = new LinkedHashMap<>(outputs);
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
