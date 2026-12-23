/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** The response of {@code whatsapp-business-send}: the response parameters are documented in the README. */
public final class WhatsappResponse extends AbstractConnectorResponse {

    private final Map<String, Object> result;

    WhatsappResponse(Map<String, Object> result) {
        this.result = result;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(result);
    }
}
