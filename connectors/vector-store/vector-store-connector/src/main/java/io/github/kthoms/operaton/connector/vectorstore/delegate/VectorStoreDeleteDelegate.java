/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.delegate;

import io.github.kthoms.operaton.connector.vectorstore.VectorStoreOperation;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.Expression;

/** JavaDelegate alternative to the {@code vector-store-delete} connector. */
public class VectorStoreDeleteDelegate extends AbstractVectorStoreDelegate {

    protected Expression store;
    protected Expression documentId;

    @Override
    protected VectorStoreOperation operation() {
        return VectorStoreOperation.DELETE;
    }

    @Override
    protected Map<String, Expression> fields() {
        Map<String, Expression> fields = new LinkedHashMap<>();
        fields.put(VectorStoreOperation.STORE, store);
        fields.put(VectorStoreOperation.DOCUMENT_ID, documentId);
        return fields;
    }
}
