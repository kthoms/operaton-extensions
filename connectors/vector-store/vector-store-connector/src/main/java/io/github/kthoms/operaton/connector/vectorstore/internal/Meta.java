/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.internal;

import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.MetadataFilterBuilder;
import io.github.kthoms.operaton.connector.vectorstore.VectorStoreException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Validates and converts metadata (stored with each chunk) and metadata filters. Keys are restricted
 * to a plain alphabet because the pgvector store writes them into SQL; values to the types LangChain4j
 * stores. Messages name the parameter and the entry's position, never a key or value taken from process
 * data. Stateless.
 */
public final class Meta {

    /** Metadata key written by the connector: the id of the document a chunk belongs to. */
    public static final String DOCUMENT_ID = "documentId";

    /** Metadata key written by the connector: the position of the chunk in its document (from 0). */
    public static final String CHUNK_INDEX = "chunkIndex";

    /** Metadata key written by the connector: the number of chunks of the document. */
    public static final String CHUNK_COUNT = "chunkCount";

    /** Keys the connector writes itself; a call cannot set them in {@code metadata}. */
    public static final Set<String> RESERVED = Set.of(DOCUMENT_ID, CHUNK_INDEX, CHUNK_COUNT);

    private static final Set<String> NUMERIC_KEYS = Set.of(CHUNK_INDEX, CHUNK_COUNT);

    /** Most entries of {@code metadata} per document. */
    public static final int MAX_ENTRIES = 50;

    /** Longest string value of a metadata entry. */
    public static final int MAX_STRING = 2000;

    /** Most values of a list in a filter. */
    public static final int MAX_IN_VALUES = 100;

    private static final Pattern KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,63}");

    private Meta() {}

    /** Whether the key has the allowed form: a letter, then letters, digits, {@code _ . -}; at most 64 characters. */
    public static boolean validKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    /**
     * The metadata of a document, checked.
     *
     * @param value the {@code metadata} input: a map of key to string or number
     * @return a copy whose values are all strings: numbers are stored in their decimal text form, so a filter
     *     compares the same way in every store (see {@link #filter(Object)})
     */
    public static Map<String, Object> metadata(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value == null) {
            return result;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new VectorStoreException("The input 'metadata' must be a map, was "
                    + value.getClass().getName());
        }
        if (map.size() > MAX_ENTRIES) {
            throw new VectorStoreException(
                    "The input 'metadata' has " + map.size() + " entries, more than the limit of " + MAX_ENTRIES);
        }
        int position = 0;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            position++;
            String where = "The input 'metadata', entry " + position + ": ";
            if (!(entry.getKey() instanceof String key) || !validKey(key)) {
                throw new VectorStoreException(where + "the key must be a string of a letter followed by letters,"
                        + " digits, '_', '.' or '-' (at most 64 characters)");
            }
            if (RESERVED.contains(key)) {
                throw new VectorStoreException(where + "the key is reserved by the connector " + RESERVED);
            }
            result.put(key, String.valueOf(scalar(entry.getValue(), where, MAX_STRING)));
        }
        return result;
    }

    /**
     * The filter of a search: all entries must match; a scalar value means equal, a list means one of. Values
     * are compared as strings (a number is compared in its decimal text form, as it was stored), identically in
     * every store; only the connector's own numeric keys {@code chunkIndex} and {@code chunkCount} are compared
     * as integers.
     *
     * @return the filter, or {@code null} if there are no entries
     */
    public static Filter filter(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new VectorStoreException(
                    "The input 'filter' must be a map, was " + value.getClass().getName());
        }
        if (map.size() > MAX_ENTRIES) {
            throw new VectorStoreException(
                    "The input 'filter' has " + map.size() + " entries, more than the limit of " + MAX_ENTRIES);
        }
        Filter result = null;
        int position = 0;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            position++;
            Filter next = entryFilter(entry, "The input 'filter', entry " + position + ": ");
            result = result == null ? next : Filter.and(result, next);
        }
        return result;
    }

    /** The filter for one document id. */
    public static Filter documentId(String id) {
        return MetadataFilterBuilder.metadataKey(DOCUMENT_ID).isEqualTo(id);
    }

    /** The filter for the chunks of a document whose index is {@code firstIndex} or higher. */
    public static Filter chunksFrom(String id, int firstIndex) {
        return Filter.and(
                MetadataFilterBuilder.metadataKey(DOCUMENT_ID).isEqualTo(id),
                MetadataFilterBuilder.metadataKey(CHUNK_INDEX).isGreaterThanOrEqualTo(firstIndex));
    }

    private static Filter entryFilter(Map.Entry<?, ?> entry, String where) {
        if (!(entry.getKey() instanceof String key) || !validKey(key)) {
            throw new VectorStoreException(where + "the key must be a string of a letter followed by letters,"
                    + " digits, '_', '.' or '-' (at most 64 characters)");
        }
        MetadataFilterBuilder builder = MetadataFilterBuilder.metadataKey(key);
        Object value = entry.getValue();
        if (value instanceof Collection<?> values) {
            if (values.isEmpty() || values.size() > MAX_IN_VALUES) {
                throw new VectorStoreException(
                        where + "a list needs between 1 and " + MAX_IN_VALUES + " values, has " + values.size());
            }
            List<Object> scalars = new ArrayList<>();
            for (Object element : values) {
                scalars.add(scalar(element, where, MAX_STRING));
            }
            Class<?> first = scalars.get(0).getClass();
            for (Object element : scalars) {
                if (!element.getClass().equals(first)) {
                    throw new VectorStoreException(where + "the values of a list must all have the same type");
                }
            }
            List<Object> converted = new ArrayList<>();
            for (Object element : scalars) {
                converted.add(filterValue(key, element, where));
            }
            return builder.isIn(converted);
        }
        Object converted = filterValue(key, scalar(value, where, MAX_STRING), where);
        if (converted instanceof Integer i) {
            return builder.isEqualTo(i.intValue());
        }
        return builder.isEqualTo((String) converted);
    }

    private static Object filterValue(String key, Object scalar, String where) {
        String text = String.valueOf(scalar);
        if (!NUMERIC_KEYS.contains(key)) {
            return text;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new VectorStoreException(where + "the key '" + key + "' is compared as an integer", e);
        }
    }

    private static Object scalar(Object value, String where, int maxString) {
        if (value instanceof String s) {
            if (s.length() > maxString) {
                throw new VectorStoreException(where + "a string value has " + s.length()
                        + " characters, more than the limit of " + maxString);
            }
            return s;
        }
        if (value instanceof Integer || value instanceof Long) {
            return value;
        }
        if (value instanceof Short || value instanceof Byte) {
            return ((Number) value).intValue();
        }
        if (value instanceof Float || value instanceof Double) {
            requireFinite(((Number) value).doubleValue(), where);
            return value;
        }
        if (value instanceof UUID uuid) {
            return uuid.toString();
        }
        throw new VectorStoreException(where + "a value must be a string, integer or decimal number, was "
                + (value == null ? "null" : value.getClass().getName()));
    }

    private static void requireFinite(double number, String where) {
        if (Double.isNaN(number) || Double.isInfinite(number)) {
            throw new VectorStoreException(where + "a decimal value must be finite (not NaN or infinite)");
        }
    }
}
