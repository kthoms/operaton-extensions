/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** The response of a connector of this extension; its parameters are documented in the README. */
final class QueueResponse extends AbstractConnectorResponse {

    private final Map<String, Object> response;

    QueueResponse(Map<String, Object> response) {
        // not Map.copyOf: the first message's fields are null for an empty queue
        this.response = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(response));
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(response);
    }
}
