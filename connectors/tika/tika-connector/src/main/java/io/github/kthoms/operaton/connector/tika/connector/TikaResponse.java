/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code tika}. Response parameters, usable in output parameter mappings: {@code operation}; for
 * {@code DETECT} {@code mediaType} and {@code supported}; for {@code EXTRACT_TEXT} {@code text}, {@code mediaType}
 * and {@code truncated}; for {@code EXTRACT_METADATA} {@code metadata} and {@code mediaType}; for
 * {@code DETECT_LANGUAGE} {@code language}, {@code confidence} and {@code score}. See
 * {@link io.github.kthoms.operaton.connector.tika.operation.TikaAction}.
 */
public class TikaResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public TikaResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
