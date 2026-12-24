/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import java.util.Arrays;

/** The flavour of Confluence a configuration talks to; it fixes the REST API paths and the authentication. */
public enum ConfluenceDeployment {

    /**
     * Confluence Cloud: REST API v2 below {@code /wiki/api/v2} for pages and comments, REST API v1 below
     * {@code /wiki/rest/api} for search and attachments (v2 has neither CQL search nor attachment upload); email
     * plus API token (basic authentication).
     */
    CLOUD("cloud", "/wiki/api/v2", "/wiki/rest/api", "/wiki"),

    /**
     * Confluence Data Center and Server: the REST API below {@code /rest/api} (there is no v2); personal access
     * token (bearer authentication).
     */
    DATA_CENTER("data-center", null, "/rest/api", "");

    private final String id;
    private final String v2Path;
    private final String contentPath;
    private final String webPath;

    ConfluenceDeployment(String id, String v2Path, String contentPath, String webPath) {
        this.id = id;
        this.v2Path = v2Path;
        this.contentPath = contentPath;
        this.webPath = webPath;
    }

    /** The value of the {@code deployment} property. */
    public String id() {
        return id;
    }

    /** The REST API v2 path below the base URL, {@code null} for Data Center, which has no v2. */
    public String v2Path() {
        return v2Path;
    }

    /** The REST API v1 path below the base URL: the {@code content}, {@code search} and attachment resources. */
    public String contentPath() {
        return contentPath;
    }

    /** The path below the base URL where the web UI lives ({@code /wiki} on Cloud, the context path root on Data Center). */
    public String webPath() {
        return webPath;
    }

    /**
     * @throws ConfluenceException for an unknown id
     */
    public static ConfluenceDeployment byId(String id) {
        return Arrays.stream(values())
                .filter(d -> d.id.equalsIgnoreCase(id))
                .findFirst()
                .orElseThrow(() -> new ConfluenceException("Unknown deployment '" + id + "'; valid deployments: "
                        + Arrays.stream(values()).map(ConfluenceDeployment::id).toList()));
    }
}
