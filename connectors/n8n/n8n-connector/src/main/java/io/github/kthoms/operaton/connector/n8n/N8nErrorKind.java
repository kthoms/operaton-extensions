/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

/**
 * Whether repeating a failed n8n call can succeed: an n8n webhook or the public API answers {@code
 * 429} (rate limited) and {@code 5xx} with conditions that pass, while {@code 400} and the other
 * client errors mean the request itself is wrong and a repeat fails the same way. Only a classification:
 * the engine's job executor retries every failed job alike.
 */
public enum N8nErrorKind {
    RETRYABLE,
    NON_RETRYABLE
}
