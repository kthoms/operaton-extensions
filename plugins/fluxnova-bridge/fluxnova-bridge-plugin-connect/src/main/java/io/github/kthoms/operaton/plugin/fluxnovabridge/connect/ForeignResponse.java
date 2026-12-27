/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.connect;

import java.util.Map;
import java.util.Objects;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** The response parameters of a Fluxnova 7 connector. */
final class ForeignResponse extends AbstractConnectorResponse {

    private final Map<String, Object> parameters;

    ForeignResponse(Map<String, Object> parameters) {
        this.parameters = Objects.requireNonNull(parameters, "parameters");
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(parameters);
    }
}
