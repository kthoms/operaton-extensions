/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

/** Where a consumer group starts reading a partition that has no checkpoint yet. */
public enum StartPosition {
    /** The oldest event the hub still retains: a first start replays the retention window. */
    EARLIEST,
    /** Only events that arrive after the consumer claimed the partition. The default (the SDK's). */
    LATEST
}
