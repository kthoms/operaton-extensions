/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import java.util.Arrays;

/** The flavour of Jira a configuration talks to; it fixes the REST API version and the authentication. */
public enum JiraDeployment {

    /** Jira Cloud: REST API v3 (bodies in Atlassian Document Format), email plus API token (basic authentication). */
    CLOUD("cloud", "/rest/api/3"),

    /** Jira Data Center and Server: REST API v2 (bodies in wiki markup), personal access token (bearer authentication). */
    DATA_CENTER("data-center", "/rest/api/2");

    private final String id;
    private final String apiPath;

    JiraDeployment(String id, String apiPath) {
        this.id = id;
        this.apiPath = apiPath;
    }

    /** The value of the {@code deployment} property. */
    public String id() {
        return id;
    }

    /** The REST API path below the base URL. */
    public String apiPath() {
        return apiPath;
    }

    /**
     * @throws JiraException for an unknown id
     */
    public static JiraDeployment byId(String id) {
        return Arrays.stream(values())
                .filter(d -> d.id.equalsIgnoreCase(id))
                .findFirst()
                .orElseThrow(() -> new JiraException("Unknown deployment '" + id + "'; valid deployments: "
                        + Arrays.stream(values()).map(JiraDeployment::id).toList()));
    }
}
