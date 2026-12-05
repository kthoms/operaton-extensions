/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.delegate;

import io.github.kthoms.operaton.connector.vectorstore.VectorStoreOperation;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.Expression;

/** JavaDelegate alternative to the {@code vector-store-search} connector; {@code resultVariable} receives the matches as a JSON value. */
public class VectorStoreSearchDelegate extends AbstractVectorStoreDelegate {

    protected Expression store;
    protected Expression query;
    protected Expression maxResults;
    protected Expression minScore;
    protected Expression filter;
    protected Expression resultVariable;

    @Override
    protected VectorStoreOperation operation() {
        return VectorStoreOperation.SEARCH;
    }

    @Override
    protected Map<String, Expression> fields() {
        Map<String, Expression> fields = new LinkedHashMap<>();
        fields.put(VectorStoreOperation.STORE, store);
        fields.put(VectorStoreOperation.QUERY, query);
        fields.put(VectorStoreOperation.MAX_RESULTS, maxResults);
        fields.put(VectorStoreOperation.MIN_SCORE, minScore);
        fields.put(VectorStoreOperation.FILTER, filter);
        fields.put(VectorStoreOperation.RESULT_VARIABLE, resultVariable);
        return fields;
    }
}
