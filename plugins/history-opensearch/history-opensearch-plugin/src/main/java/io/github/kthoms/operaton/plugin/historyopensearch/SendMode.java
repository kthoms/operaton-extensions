/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

/** How the documents of a committed transaction reach OpenSearch. */
public enum SendMode {
    /**
     * Queue the documents; a background thread writes them in bulk requests (by batch size or flush
     * interval). Cheapest for the engine, but documents of a crashed JVM that are still queued are lost
     * and write errors cannot reach the caller. This is the default.
     */
    ASYNC,
    /**
     * The plugin's sender thread writes the documents of each transaction, with retries, before it takes the next
     * one (no batching across transactions, back pressure on the queue). Write errors are logged and counted; they
     * cannot reach the caller, because the engine thread does not wait for the write.
     */
    SYNC
}
