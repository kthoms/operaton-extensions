/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import io.github.kthoms.operaton.connector.vectorstore.internal.JsonValues;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * The three operations with their input and output parameter names, shared by the connectors and the
 * delegates so both accept exactly the same inputs. Stateless.
 */
public enum VectorStoreOperation {

    /** {@code vector-store-ingest}: split a document, embed the chunks and store them. */
    INGEST("vector-store-ingest"),

    /** {@code vector-store-search}: the chunks closest to a query. */
    SEARCH("vector-store-search"),

    /** {@code vector-store-delete}: remove a document's chunks. */
    DELETE("vector-store-delete");

    // inputs
    public static final String STORE = "store";
    public static final String DOCUMENT_ID = "documentId";
    public static final String TEXT = "text";
    public static final String FILE = "file";
    public static final String CHARSET = "charset";
    public static final String CHUNK_SIZE = "chunkSize";
    public static final String CHUNK_OVERLAP = "chunkOverlap";
    public static final String METADATA = "metadata";
    public static final String REPLACE = "replace";
    public static final String QUERY = "query";
    public static final String MAX_RESULTS = "maxResults";
    public static final String MIN_SCORE = "minScore";
    public static final String FILTER = "filter";
    public static final String RESULT_VARIABLE = "resultVariable";

    // outputs
    public static final String CHUNK_COUNT = "chunkCount";
    public static final String MATCHES = "matches";
    public static final String TEXTS = "texts";
    public static final String MATCH_COUNT = "matchCount";
    public static final String EMBEDDING_MODEL = "embeddingModel";

    private final String connectorId;

    VectorStoreOperation(String connectorId) {
        this.connectorId = connectorId;
    }

    /** The Connect connector id. */
    public String connectorId() {
        return connectorId;
    }

    /** The input parameter names this operation accepts. */
    public Set<String> inputs() {
        return switch (this) {
            case INGEST ->
                new LinkedHashSet<>(List.of(
                        STORE,
                        DOCUMENT_ID,
                        TEXT,
                        FILE,
                        CHARSET,
                        CHUNK_SIZE,
                        CHUNK_OVERLAP,
                        METADATA,
                        REPLACE,
                        RESULT_VARIABLE));
            case SEARCH -> new LinkedHashSet<>(List.of(STORE, QUERY, MAX_RESULTS, MIN_SCORE, FILTER, RESULT_VARIABLE));
            case DELETE -> new LinkedHashSet<>(List.of(STORE, DOCUMENT_ID));
        };
    }

    /**
     * Runs the operation.
     *
     * @param inputs input parameters by name; {@code null} values count as absent
     * @param service the engine's service
     * @param execution the calling execution, {@code null} outside one
     * @param configuration the engine configuration (for storing matches), {@code null} outside an engine
     * @return the output parameters
     */
    public Map<String, Object> execute(
            Map<String, Object> inputs,
            VectorStoreService service,
            VariableScope execution,
            ProcessEngineConfigurationImpl configuration) {
        checkInputs(inputs);
        String resultVariable = string(inputs, RESULT_VARIABLE);
        Map<String, Object> outputs = new LinkedHashMap<>();
        Object resultVariableValue = null;
        switch (this) {
            case INGEST -> {
                IngestResult result = service.ingest(new VectorStoreService.IngestRequest(
                        string(inputs, STORE),
                        string(inputs, DOCUMENT_ID),
                        inputs.get(TEXT),
                        inputs.get(FILE),
                        string(inputs, CHARSET),
                        integer(inputs, CHUNK_SIZE),
                        integer(inputs, CHUNK_OVERLAP),
                        inputs.get(METADATA),
                        bool(inputs, REPLACE)));
                outputs.put(DOCUMENT_ID, result.documentId());
                outputs.put(CHUNK_COUNT, result.chunkCount());
                outputs.put(EMBEDDING_MODEL, result.embeddingModel());
                resultVariableValue = result.chunkCount();
            }
            case SEARCH -> {
                SearchResult result = service.search(new VectorStoreService.SearchRequest(
                        string(inputs, STORE),
                        string(inputs, QUERY),
                        integer(inputs, MAX_RESULTS),
                        decimal(inputs, MIN_SCORE),
                        inputs.get(FILTER)));
                List<Map<String, Object>> matches = new ArrayList<>();
                List<String> texts = new ArrayList<>();
                for (SearchMatch match : result.matches()) {
                    matches.add(match.toMap());
                    texts.add(match.text());
                }
                outputs.put(MATCHES, matches);
                outputs.put(TEXTS, texts);
                outputs.put(MATCH_COUNT, matches.size());
                outputs.put(EMBEDDING_MODEL, result.embeddingModel());
                if (resultVariable != null) {
                    resultVariableValue = JsonValues.json(matches, configuration);
                }
            }
            case DELETE -> {
                DeleteResult result = service.delete(string(inputs, STORE), string(inputs, DOCUMENT_ID));
                outputs.put(DOCUMENT_ID, result.documentId());
            }
        }
        if (resultVariable != null) {
            if (execution == null) {
                throw new VectorStoreException(RESULT_VARIABLE + " needs a process execution; none is available here");
            }
            execution.setVariable(resultVariable, resultVariableValue);
        }
        return outputs;
    }

    private void checkInputs(Map<String, Object> inputs) {
        Set<String> accepted = inputs();
        for (String name : inputs.keySet()) {
            String normalized = name.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
            if (normalized.contains("apikey") || normalized.contains("password") || normalized.contains("secret")) {
                throw new VectorStoreException("'" + name + "' is not accepted: credentials are configured per "
                        + "store and embedding model (operaton.extensions.connector.vector-store.*) and never "
                        + "passed as process data");
            }
            if (!accepted.contains(name)) {
                throw new VectorStoreException(
                        "Unknown input parameter '" + name + "' for " + connectorId + "; accepted: " + accepted);
            }
        }
    }

    private static String string(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof String s) {
            return s.isBlank() ? null : s;
        }
        throw new VectorStoreException("The input '" + name + "' must be a string, was "
                + value.getClass().getName());
    }

    private static Integer integer(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            long number = ((Number) value).longValue();
            if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
                throw new VectorStoreException("The input '" + name + "' is out of range");
            }
            return (int) number;
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Integer.valueOf(s.trim());
            } catch (NumberFormatException e) {
                throw new VectorStoreException("The input '" + name + "' must be an integer", e);
            }
        }
        throw new VectorStoreException("The input '" + name + "' must be an integer, was "
                + value.getClass().getName());
    }

    private static Double decimal(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value == null) {
            return null;
        }
        double number;
        if (value instanceof Number n) {
            number = n.doubleValue();
        } else if (value instanceof String s && !s.isBlank()) {
            try {
                number = Double.parseDouble(s.trim());
            } catch (NumberFormatException e) {
                throw new VectorStoreException("The input '" + name + "' must be a number", e);
            }
        } else {
            throw new VectorStoreException("The input '" + name + "' must be a number, was "
                    + value.getClass().getName());
        }
        if (Double.isNaN(number) || Double.isInfinite(number)) {
            throw new VectorStoreException("The input '" + name + "' must be a finite number");
        }
        return number;
    }

    private static Boolean bool(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof String s
                && (s.trim().equalsIgnoreCase("true") || s.trim().equalsIgnoreCase("false"))) {
            return Boolean.valueOf(s.trim());
        }
        throw new VectorStoreException("The input '" + name + "' must be true or false");
    }
}
