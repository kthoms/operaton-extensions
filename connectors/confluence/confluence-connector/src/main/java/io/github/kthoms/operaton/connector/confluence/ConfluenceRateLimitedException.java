/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import java.time.Duration;
import java.util.List;

/** Confluence keeps answering HTTP 429 after the bounded retries, or asks for a longer wait than {@code max-retry-wait}. */
public class ConfluenceRateLimitedException extends ConfluenceApiException {

    private static final long serialVersionUID = 1L;

    public ConfluenceRateLimitedException(String message, Duration retryAfter) {
        super(message, 429, List.of(), retryAfter);
    }
}
