/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import io.github.kthoms.operaton.connector.gitlab.internal.Codes;
import io.github.kthoms.operaton.connector.gitlab.internal.Json;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns a non-2xx GitLab answer into an exception. The message carries the HTTP status, GitLab's
 * message when it is a short plain sentence, the field names and short messages of validation errors
 * when they are plain, and the {@code x-request-id}; never the path, the query or free text, which can
 * hold project, branch and user names of process data and would be stored in the engine database and
 * shown in Cockpit.
 */
final class Failures {

    private static final Logger LOG = LoggerFactory.getLogger(Failures.class);

    private Failures() {}

    /**
     * @param what the call, for example {@code POST /projects/{id}/issues}; free of identifiers of the request
     * @param account the account name
     */
    static GitlabApiException of(String what, String account, HttpCaller.Raw raw, java.time.Clock clock) {
        String requestId =
                Codes.requestId(raw.headers().firstValue("x-request-id").orElse(null));
        String message = null;
        List<String> details = new ArrayList<>();
        try {
            Map<String, Object> json = Json.readObject(new String(raw.body(), StandardCharsets.UTF_8));
            Object text = json.get("message") != null ? json.get("message") : json.get("error");
            if (text instanceof String s) {
                message = Codes.plainMessage(s);
            } else if (text instanceof Map<?, ?> fields) {
                // validation errors: {"title": ["is too long"], "base": ["..."]}
                for (Map.Entry<?, ?> entry : fields.entrySet()) {
                    String field = entry.getKey() instanceof String f ? Codes.identifier(f) : null;
                    if (field != null && entry.getValue() instanceof List<?> reasons) {
                        for (Object reason : reasons) {
                            String plain = reason instanceof String r ? Codes.plainMessage(r) : null;
                            if (plain != null) {
                                details.add(field + " " + plain);
                            }
                        }
                    }
                }
            }
        } catch (GitlabException notJson) {
            // not a GitLab error body (a proxy page, an empty answer): the status says enough
            LOG.debug("The error answer of account '{}' is not a JSON object", account);
        }
        HttpCaller.RateLimit limit = HttpCaller.rateLimit(raw, clock);
        String suffix = (requestId == null ? "" : " (request-id " + requestId + ")") + " [account '" + account + "']";
        if (limit != null) {
            return new GitlabRateLimitedException(
                    what + " was rate limited by GitLab (HTTP " + raw.status() + "); the limit resets at "
                            + limit.resetAt() + ", in " + readable(limit.delay()) + " (retryable)" + suffix,
                    raw.status(),
                    requestId,
                    limit.delay(),
                    limit.resetAt());
        }
        String text = (message == null ? "" : " " + message) + (details.isEmpty() ? "" : " " + details);
        String hint = raw.status() == 301 || raw.status() == 302 || raw.status() == 307 || raw.status() == 308
                ? " (the resource moved; use its new name)"
                : "";
        return new GitlabApiException(
                what + " failed with HTTP " + raw.status() + text + hint
                        + (GitlabApiException.isRetryable(raw.status()) ? " (retryable)" : " (not retryable)")
                        + suffix,
                raw.status(),
                requestId,
                HttpCaller.retryAfter(raw.headers()));
    }

    private static String readable(Duration duration) {
        return duration.toString();
    }
}
