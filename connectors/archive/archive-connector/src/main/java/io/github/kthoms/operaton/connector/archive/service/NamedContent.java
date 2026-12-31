/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

/**
 * A file to put into an archive.
 *
 * @param path the entry path; checked like the paths of an archive that is read
 * @param content the content
 */
public record NamedContent(String path, byte[] content) {}
