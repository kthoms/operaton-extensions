/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import java.util.List;

/**
 * Outcome of a search: the matches, best first (empty when nothing reaches the minimum score).
 *
 * @param matches the matches, best first
 * @param embeddingModel the embedding model (configured name) used for the query
 */
public record SearchResult(List<SearchMatch> matches, String embeddingModel) {

    public SearchResult {
        matches = List.copyOf(matches);
    }
}
