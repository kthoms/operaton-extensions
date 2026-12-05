/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code cloudevents}. Response parameters, usable in output parameter mappings: {@code id}, {@code type},
 * {@code source}, {@code target}, {@code mode}, {@code deliveryMode} and, for {@code IMMEDIATE} delivery,
 * {@code status}. See {@link io.github.kthoms.operaton.connector.cloudevents.outbound.EmitAction}.
 */
public class CloudEventsResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    /** Creates the response. */
    public CloudEventsResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
