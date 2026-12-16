/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

/**
 * Whether repeating a failed PagerDuty call can succeed: the PagerDuty Events API answers {@code
 * 429} (rate limited) and {@code 5xx} with conditions that pass, while {@code 400} and the other
 * client errors mean the request itself is wrong and a repeat fails the same way.
 */
public enum PagerDutyErrorKind {
    RETRYABLE,
    NON_RETRYABLE
}
