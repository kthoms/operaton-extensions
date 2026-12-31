/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

/**
 * A file entry and its content.
 *
 * @param entry the entry
 * @param content the uncompressed content
 */
public record ExtractedFile(ArchiveEntry entry, byte[] content) {}
