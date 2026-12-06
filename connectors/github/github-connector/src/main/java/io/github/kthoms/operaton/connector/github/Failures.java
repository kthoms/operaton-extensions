/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import io.github.kthoms.operaton.connector.github.internal.Codes;
import io.github.kthoms.operaton.connector.github.internal.Json;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns a non-2xx GitHub answer into an exception. The message carries the HTTP status, GitHub's
 * message when it is a short plain sentence, the {@code code} and {@code field} of validation errors
 * when they are identifiers, and the {@code x-github-request-id}; never the path, the query or free
 * text, which can hold repository, branch and user names of process data and would be stored in the
 * engine database and shown in Cockpit.
 */
final class Failures {

    private static final Logger LOG = LoggerFactory.getLogger(Failures.class);

    private Failures() {}

    /**
     * @param what the call, for example {@code POST /repos}; already free of identifiers of the request
     * @param account the account name
     */
    static GithubApiException of(String what, String account, HttpCaller.Raw raw, java.time.Clock clock) {
        String requestId =
                Codes.requestId(raw.headers().firstValue("x-github-request-id").orElse(null));
        String message = null;
        List<String> details = new ArrayList<>();
        try {
            Map<String, Object> json = Json.readObject(new String(raw.body(), StandardCharsets.UTF_8));
            if (json.get("message") instanceof String s) {
                message = Codes.plainMessage(s);
            }
            if (json.get("errors") instanceof List<?> errors) {
                for (Object error : errors) {
                    if (error instanceof Map<?, ?> entry) {
                        String code = entry.get("code") instanceof String c ? Codes.identifier(c) : null;
                        String field = entry.get("field") instanceof String f ? Codes.identifier(f) : null;
                        if (code != null) {
                            details.add(field == null ? code : field + ": " + code);
                        }
                    }
                }
            }
        } catch (GithubException notJson) {
            // not a GitHub error body (a proxy page, an empty answer): the status says enough
            LOG.debug("The error answer of account '{}' is not a JSON object", account);
        }
        HttpCaller.RateLimit limit = HttpCaller.rateLimit(raw, clock);
        String suffix = (requestId == null ? "" : " (request-id " + requestId + ")") + " [account '" + account + "']";
        if (limit != null) {
            String resource = Codes.identifier(
                    raw.headers().firstValue("x-ratelimit-resource").orElse(null));
            return new GithubRateLimitedException(
                    what + " was rate limited by GitHub (HTTP " + raw.status()
                            + (resource == null ? "" : ", " + resource) + "); the limit resets at " + limit.resetAt()
                            + ", in " + readable(limit.delay()) + suffix,
                    raw.status(),
                    requestId,
                    limit.delay(),
                    limit.resetAt());
        }
        String text = (message == null ? "" : " " + message) + (details.isEmpty() ? "" : " " + details);
        String hint = raw.status() == 301 || raw.status() == 302 || raw.status() == 307 || raw.status() == 308
                ? " (the resource moved; use its new name)"
                : "";
        return new GithubApiException(
                what + " failed with HTTP " + raw.status() + text + hint + suffix,
                raw.status(),
                requestId,
                HttpCaller.retryAfter(raw.headers()));
    }

    private static String readable(Duration duration) {
        return duration.toString();
    }
}
