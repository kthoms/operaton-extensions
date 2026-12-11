/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** The response of {@code hubspot}: the response parameters are documented in the README. */
public final class HubSpotResponse extends AbstractConnectorResponse {

    private final Map<String, Object> result;

    HubSpotResponse(Map<String, Object> result) {
        this.result = result;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(result);
    }
}
