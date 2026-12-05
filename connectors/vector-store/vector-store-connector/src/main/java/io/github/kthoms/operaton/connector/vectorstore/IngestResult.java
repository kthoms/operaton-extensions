/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

/**
 * Outcome of an ingest.
 *
 * @param documentId the id the document was stored under
 * @param chunkCount the number of chunks written
 * @param embeddingModel the embedding model (configured name) that produced the vectors
 */
public record IngestResult(String documentId, int chunkCount, String embeddingModel) {}
