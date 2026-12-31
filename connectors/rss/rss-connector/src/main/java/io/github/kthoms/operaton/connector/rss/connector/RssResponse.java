/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code rss-fetch}. Response parameters, usable in output parameter mappings: {@code entries},
 * {@code entryCount}, {@code notModified}, {@code hasMore}, {@code markerFound}, {@code nextSinceId},
 * {@code nextSinceDate}, {@code etag}, {@code lastModified}, {@code feedTitle}, {@code feedLink}, {@code feedType}.
 * See {@link io.github.kthoms.operaton.connector.rss.operation.RssAction}.
 */
public class RssResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    /** @param outputs the outputs of the operation */
    public RssResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
