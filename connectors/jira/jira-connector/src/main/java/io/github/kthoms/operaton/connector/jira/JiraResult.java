/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import io.github.kthoms.operaton.connector.jira.internal.Json;
import java.util.Map;

/**
 * A successful (2xx) answer of Jira.
 *
 * @param status the HTTP status
 * @param body the answer body as text; empty for HTTP 204
 * @param resource what was called, for example {@code issue}, used in error messages
 * @param instance the name of the instance, used in error messages
 */
public record JiraResult(int status, String body, String resource, String instance) {

    /**
     * The body as a JSON object.
     *
     * @throws JiraException when the answer has no body or the body is no JSON object
     */
    public Map<String, Object> object() {
        if (body == null || body.isBlank()) {
            throw new JiraException("Jira instance '" + instance + "': the answer for " + resource + " (HTTP " + status
                    + ") has no body, but a JSON object was expected");
        }
        try {
            return Json.readObject(body);
        } catch (JiraException e) {
            throw new JiraException(
                    "Jira instance '" + instance + "': the answer for " + resource + " (HTTP " + status
                            + ") is not a JSON object",
                    e);
        }
    }
}
