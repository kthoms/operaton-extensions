/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

/** Where a consumer starts reading a shard that has no checkpoint yet. */
public enum StartPosition {
    /** The oldest record the stream still retains ({@code TRIM_HORIZON}): a first start replays the retention window. */
    EARLIEST,
    /** Only records that arrive after the consumer first read the shard ({@code LATEST}). The default. */
    LATEST
}
