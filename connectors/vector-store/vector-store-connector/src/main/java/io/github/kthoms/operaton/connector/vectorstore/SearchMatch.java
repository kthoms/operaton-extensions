/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One chunk found by a similarity search.
 *
 * @param id the id of the chunk in the store
 * @param text the text of the chunk
 * @param score relevance between 0 and 1 (cosine similarity mapped to that range); higher is closer
 * @param documentId the id of the document the chunk belongs to
 * @param chunkIndex the position of the chunk in its document, from 0
 * @param metadata the metadata given when the document was ingested, every value as a string (the stores
 *     differ in whether they keep numbers, so the connector reports one form)
 */
public record SearchMatch(
        String id, String text, double score, String documentId, Integer chunkIndex, Map<String, String> metadata) {

    /** The match as a plain map, for process variables: {@code id, text, score, documentId, chunkIndex, metadata}. */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("text", text);
        map.put("score", score);
        map.put("documentId", documentId);
        map.put("chunkIndex", chunkIndex);
        map.put("metadata", new LinkedHashMap<String, Object>(metadata));
        return map;
    }
}
