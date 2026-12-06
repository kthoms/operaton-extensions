/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.opensearch.internal.RestClient;
import java.util.Set;

/**
 * One validated, ready OpenSearch connection: the REST client and the defaults of the calls. Credentials are not
 * exposed. Thread-safe.
 */
public final class OpenSearchConnection {

    private static final Set<String> REFRESH = Set.of("true", "false", "wait_for");

    private final String name;
    private final String defaultIndex;
    private final String refresh;
    private final int defaultSize;
    private final int maxSize;
    private final RestClient rest;

    OpenSearchConnection(String name, OpenSearchConnectionProperties p, ObjectMapper json) {
        this.name = name;
        this.rest = new RestClient(name, p, json);
        this.defaultIndex = p.getDefaultIndex() == null || p.getDefaultIndex().isBlank() ? null : p.getDefaultIndex();
        this.refresh = p.getRefresh() == null ? "false" : p.getRefresh().trim();
        if (!REFRESH.contains(refresh)) {
            throw new OpenSearchConnectorException(
                    "Connection '" + name + "': refresh must be true, false or wait_for, but is '" + refresh + "'");
        }
        this.defaultSize = p.getDefaultSize();
        this.maxSize = p.getMaxSize();
        if (maxSize < 1) {
            throw new OpenSearchConnectorException(
                    "Connection '" + name + "': max-size must be at least 1, but is " + maxSize);
        }
        if (defaultSize < 1 || defaultSize > maxSize) {
            throw new OpenSearchConnectorException("Connection '" + name + "': default-size must be between 1 and "
                    + "max-size (" + maxSize + "), but is " + defaultSize);
        }
    }

    public String name() {
        return name;
    }

    /** The index used when a call gives none, or {@code null}. */
    public String defaultIndex() {
        return defaultIndex;
    }

    /** The default refresh policy: {@code true}, {@code false} or {@code wait_for}. */
    public String refresh() {
        return refresh;
    }

    public int defaultSize() {
        return defaultSize;
    }

    public int maxSize() {
        return maxSize;
    }

    public RestClient rest() {
        return rest;
    }

    @Override
    public String toString() {
        return "OpenSearchConnection[" + name + "]";
    }
}
