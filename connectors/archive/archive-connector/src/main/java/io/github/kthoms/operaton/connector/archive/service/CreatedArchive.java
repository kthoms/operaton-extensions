/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

/**
 * A created archive.
 *
 * @param bytes the archive
 * @param entryCount the number of entries written
 */
public record CreatedArchive(byte[] bytes, int entryCount) {}
