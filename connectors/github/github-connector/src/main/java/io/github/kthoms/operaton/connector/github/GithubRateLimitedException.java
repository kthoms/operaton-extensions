/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import java.time.Duration;
import java.time.Instant;

/**
 * GitHub's primary or secondary rate limit rejected the call and the wait is longer than {@code
 * max-retry-wait}, or the limit persisted after the bounded retries. The message names the time at
 * which the limit resets. Never a BPMN error: the job fails and its retry cycle waits it out.
 */
public class GithubRateLimitedException extends GithubApiException {

    private static final long serialVersionUID = 1L;

    private final transient Instant resetAt;

    /**
     * @param resetAt when GitHub allows the next call: the {@code x-ratelimit-reset} time, or now plus the wait
     * @param retryAfter the wait derived from {@code retry-after} or the reset time
     */
    public GithubRateLimitedException(
            String message, int httpStatus, String requestId, Duration retryAfter, Instant resetAt) {
        super(message, httpStatus, requestId, retryAfter);
        this.resetAt = resetAt;
    }

    /** Always {@code null}: a rate limit is never selectable as a BPMN error, whatever its HTTP status. */
    @Override
    public String errorKind() {
        return null;
    }

    /** When GitHub allows the next call. */
    public Instant getResetAt() {
        return resetAt;
    }
}
