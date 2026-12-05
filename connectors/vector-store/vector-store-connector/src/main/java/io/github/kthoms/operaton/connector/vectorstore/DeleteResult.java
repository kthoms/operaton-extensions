/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

/**
 * Outcome of a delete. Deleting a document that is not in the store succeeds (the store reports no count).
 *
 * @param documentId the id whose chunks were removed
 */
public record DeleteResult(String documentId) {}
