/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import io.github.kthoms.operaton.connector.zendesk.internal.Json;
import java.util.Map;

/**
 * A successful (2xx) answer of Zendesk.
 *
 * @param status the HTTP status
 * @param body the answer body as text; empty for HTTP 204
 * @param resource what was called, for example {@code ticket 123}, used in error messages
 * @param instance the name of the instance, used in error messages
 */
public record ZendeskResult(int status, String body, String resource, String instance) {

    /**
     * The body as a JSON object.
     *
     * @throws ZendeskException when the answer has no body or the body is no JSON object
     */
    public Map<String, Object> object() {
        if (body == null || body.isBlank()) {
            throw new ZendeskException("Zendesk instance '" + instance + "': the answer for " + resource + " (HTTP "
                    + status + ") has no body, but a JSON object was expected");
        }
        try {
            return Json.readObject(body);
        } catch (ZendeskException e) {
            throw new ZendeskException(
                    "Zendesk instance '" + instance + "': the answer for " + resource + " (HTTP " + status
                            + ") is not a JSON object",
                    e);
        }
    }
}
