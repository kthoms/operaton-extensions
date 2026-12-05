/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.time.Duration;

/**
 * The chat system keeps answering HTTP 429 after the bounded retries, or asks for a longer wait
 * than {@code max-retry-wait}.
 */
public class ChatRateLimitedException extends ChatSendException {

    private static final long serialVersionUID = 1L;

    private final transient Duration retryAfter;

    /**
     * @param retryAfter the wait the provider asked for in its last answer; may be {@code null}
     */
    public ChatRateLimitedException(String message, Duration retryAfter) {
        super(message, 429, "rate_limited");
        this.retryAfter = retryAfter;
    }

    /** The wait the provider asked for in its last answer, or {@code null} when it named none. */
    public Duration getRetryAfter() {
        return retryAfter;
    }
}
