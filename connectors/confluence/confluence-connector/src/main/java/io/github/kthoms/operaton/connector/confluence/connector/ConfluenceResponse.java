/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** The response of a Confluence connector: the response parameters are documented in the README. */
public final class ConfluenceResponse extends AbstractConnectorResponse {

    private final Map<String, Object> result;

    ConfluenceResponse(Map<String, Object> result) {
        this.result = result;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(result);
    }
}
