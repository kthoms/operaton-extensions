/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

/**
 * The outcome of archiving one process instance.
 *
 * @param processInstanceId the process instance
 * @param bucket the bucket of the archive document
 * @param key the key of the archive document
 * @param sizeBytes the stored size in bytes (after compression)
 * @param written {@code true} if this call wrote the document, {@code false} if it already existed
 *     and was kept
 */
public record ArchiveResult(String processInstanceId, String bucket, String key, long sizeBytes, boolean written) {}
