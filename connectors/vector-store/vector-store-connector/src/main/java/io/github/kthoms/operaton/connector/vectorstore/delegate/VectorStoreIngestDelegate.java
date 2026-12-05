/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.delegate;

import io.github.kthoms.operaton.connector.vectorstore.VectorStoreOperation;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.Expression;

/** JavaDelegate alternative to the {@code vector-store-ingest} connector; {@code resultVariable} receives the number of chunks. */
public class VectorStoreIngestDelegate extends AbstractVectorStoreDelegate {

    protected Expression store;
    protected Expression documentId;
    protected Expression text;
    protected Expression file;
    protected Expression charset;
    protected Expression chunkSize;
    protected Expression chunkOverlap;
    protected Expression metadata;
    protected Expression replace;
    protected Expression resultVariable;

    @Override
    protected VectorStoreOperation operation() {
        return VectorStoreOperation.INGEST;
    }

    @Override
    protected Map<String, Expression> fields() {
        Map<String, Expression> fields = new LinkedHashMap<>();
        fields.put(VectorStoreOperation.STORE, store);
        fields.put(VectorStoreOperation.DOCUMENT_ID, documentId);
        fields.put(VectorStoreOperation.TEXT, text);
        fields.put(VectorStoreOperation.FILE, file);
        fields.put(VectorStoreOperation.CHARSET, charset);
        fields.put(VectorStoreOperation.CHUNK_SIZE, chunkSize);
        fields.put(VectorStoreOperation.CHUNK_OVERLAP, chunkOverlap);
        fields.put(VectorStoreOperation.METADATA, metadata);
        fields.put(VectorStoreOperation.REPLACE, replace);
        fields.put(VectorStoreOperation.RESULT_VARIABLE, resultVariable);
        return fields;
    }
}
