/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.time.Instant;

/**
 * One entry of an archive as it was read.
 *
 * @param name the normalized path, with {@code /} separators (see the README on entry paths)
 * @param directory whether the entry is a directory
 * @param size the uncompressed size in bytes, as counted while reading (not as the archive header claims)
 * @param lastModified the modification time the archive records, or {@code null} when it records none
 */
public record ArchiveEntry(String name, boolean directory, long size, Instant lastModified) {}
