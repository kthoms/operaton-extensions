/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import io.github.kthoms.operaton.connector.keycloakadmin.internal.Json;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns a non-2xx answer of the Admin REST API into a {@link KeycloakAdminApiException}. Keycloak answers
 * errors as {@code {"errorMessage": "..."}} (admin resources) or {@code {"error": "...", "error_description":
 * "..."}} (OAuth endpoints and some admin errors). The message quotes that text only when it is a short plain
 * sentence of letters, spaces and simple punctuation, so a text that echoes an email address or an id (which
 * contain digits, {@code @} or other characters) does not reach the incident message stored in the engine
 * database. This is a character filter, not a guarantee: a text that echoes a name made of letters only passes.
 * The full text stays in {@link KeycloakAdminApiException#getDetail()}.
 */
final class Failures {

    private static final Logger LOG = LoggerFactory.getLogger(Failures.class);
    private static final Pattern PLAIN = Pattern.compile("[A-Za-z][A-Za-z ,.'_-]{0,119}");

    private Failures() {}

    /**
     * @param described the call, for example {@code Keycloak POST /users (connection 'hr', realm 'staff')}; free
     *     of user data
     */
    static KeycloakAdminApiException of(String described, KeycloakHttp.Response response) {
        String detail = detail(response);
        String plain = detail != null && PLAIN.matcher(detail).matches() ? detail : null;
        return new KeycloakAdminApiException(
                described + " failed with HTTP " + response.status() + (plain == null ? "" : ": " + plain)
                        + hint(response),
                response.status(),
                detail);
    }

    /** Keycloak's error text, or {@code null} when the body is none of its error shapes. */
    static String detail(KeycloakHttp.Response response) {
        for (String key : new String[] {"errorMessage", "error_description", "error"}) {
            String text = field(response, key);
            if (text != null) {
                return text;
            }
        }
        return null;
    }

    /**
     * A text field of the error body, or {@code null} when the body has none: an error answer without a JSON
     * body (a proxy page, an empty answer) is still an error, and its status says enough.
     */
    static String field(KeycloakHttp.Response response, String key) {
        if (response.body().length == 0) {
            return null;
        }
        Map<String, Object> json;
        try {
            json = Json.readObject(response.text(), "the error answer");
        } catch (KeycloakAdminException notJson) {
            LOG.debug("The error answer (HTTP {}) is not a JSON object: {}", response.status(), notJson.getMessage());
            return null;
        }
        return json.get(key) instanceof String text && !text.isBlank() ? text.trim() : null;
    }

    private static String hint(KeycloakHttp.Response response) {
        return switch (response.status()) {
            case 401 -> " (the access token was refused; check the client's credentials)";
            case 403 ->
                " (the service account of the client lacks a realm-management role for this call, see the" + " README)";
            case 301, 302, 303, 307, 308 -> " (redirects are not followed; check server-url)";
            default -> "";
        };
    }
}
