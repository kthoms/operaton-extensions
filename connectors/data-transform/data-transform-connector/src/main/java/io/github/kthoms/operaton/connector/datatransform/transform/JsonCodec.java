/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import com.dashjoin.jsonata.Jsonata;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes JSON for the engines: strict parsing (no duplicate keys, no trailing content, no comments), a bound
 * on string length, conversion between Jackson's, the process's and JSONata's Java representations, and a writer that
 * stops at the output limit. Thread-safe: the mapper is configured once and not changed.
 */
final class JsonCodec {

    /** Objects and arrays nested deeper than this are rejected when reading and when writing. */
    private static final int MAX_NESTING = 1_000;

    /** A whole double up to this magnitude (2^53) is written as an integer, as JavaScript's JSON does. */
    private static final double MAX_SAFE_INTEGER = 9_007_199_254_740_992d;

    private final ObjectMapper mapper;

    JsonCodec(Settings settings) {
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(MAX_NESTING)
                        .maxStringLength((int) Math.min(settings.maxInputBytes(), Integer.MAX_VALUE))
                        .build())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
                .build();
        mapper = new ObjectMapper(factory).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    /**
     * Parses JSON text into maps, lists, strings, numbers and booleans.
     *
     * @param source a {@code String} or a {@code byte[]} (UTF-8, UTF-16 or UTF-32, detected)
     * @return the parsed value; {@code null} for the JSON text {@code null}
     * @throws DataTransformException when the text is not one valid JSON value
     */
    Object parse(Object source) {
        try {
            return source instanceof byte[] bytes
                    ? mapper.readValue(bytes, Object.class)
                    : mapper.readValue((String) source, Object.class);
        } catch (JsonProcessingException e) {
            throw invalid(e);
        } catch (IOException e) {
            throw DataTransformException.libraryFailure("The input JSON cannot be read", e);
        }
    }

    /**
     * Parses JSON text into a tree.
     *
     * @param source a {@code String} or a {@code byte[]}
     * @throws DataTransformException when the text is not one valid JSON value
     */
    JsonNode tree(Object source) {
        try {
            JsonNode node = source instanceof byte[] bytes ? mapper.readTree(bytes) : mapper.readTree((String) source);
            if (node == null || node.isMissingNode()) {
                throw new DataTransformException("The input is not valid JSON: it is empty");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw invalid(e);
        } catch (IOException e) {
            throw DataTransformException.libraryFailure("The input JSON cannot be read", e);
        }
    }

    /** The failure for text that is not JSON: position and a fixed category, never the library's text (it quotes the token). */
    private static DataTransformException invalid(JsonProcessingException e) {
        var location = e.getLocation();
        String where = location == null || location.getLineNr() < 0
                ? ""
                : " (line %d, column %d)".formatted(location.getLineNr(), location.getColumnNr());
        String original = e.getOriginalMessage() == null ? "" : e.getOriginalMessage();
        String category;
        if (e instanceof com.fasterxml.jackson.core.exc.StreamConstraintsException) {
            category = "a structural limit is exceeded (nesting depth or string length)";
        } else if (e instanceof com.fasterxml.jackson.core.io.JsonEOFException
                || original.startsWith("Unexpected end")) {
            category = "unexpected end of input";
        } else if (original.startsWith("Duplicate field")) {
            category = "duplicate object key";
        } else if (original.startsWith("Trailing token")
                || original.startsWith("Unexpected character") && original.contains("expected space")) {
            category = "content after the document";
        } else if (original.startsWith("No content")) {
            category = "the input is empty";
        } else {
            category = "syntax error";
        }
        return DataTransformException.libraryFailure("The input is not valid JSON%s: %s".formatted(where, category), e);
    }

    /**
     * Copies a JSON-compatible Java value into the form JSONata evaluates: maps with string keys, lists, strings,
     * numbers and booleans, with every {@code null} as JSONata's null marker. A new structure; the argument is not
     * changed.
     *
     * @throws DataTransformException for a value that is not JSON-compatible
     */
    Object toJsonata(Object value, String what) {
        return toJsonata(value, what, 0);
    }

    private Object toJsonata(Object value, String what, int depth) {
        if (depth > MAX_NESTING) {
            throw new DataTransformException("%s is nested deeper than %d levels".formatted(what, MAX_NESTING));
        }
        if (value == null) {
            return Jsonata.NULL_VALUE;
        }
        if (value instanceof CharSequence text) {
            return text.toString();
        }
        if (value instanceof Boolean || value instanceof Integer || value instanceof Long || value instanceof Double) {
            return value;
        }
        if (value instanceof BigInteger big) {
            return big.bitLength() < 64 ? (Object) big.longValue() : (Object) big.doubleValue();
        }
        if (value instanceof BigDecimal || value instanceof Float || value instanceof Short || value instanceof Byte) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof CharSequence key)) {
                    throw new DataTransformException("%s has a map key that is not a string".formatted(what));
                }
                copy.put(key.toString(), toJsonata(entry.getValue(), what, depth + 1));
            }
            return copy;
        }
        if (value instanceof Iterable<?> items) {
            List<Object> copy = new ArrayList<>();
            for (Object item : items) {
                copy.add(toJsonata(item, what, depth + 1));
            }
            return copy;
        }
        if (value instanceof Object[] array) {
            List<Object> copy = new ArrayList<>(array.length);
            for (Object item : array) {
                copy.add(toJsonata(item, what, depth + 1));
            }
            return copy;
        }
        throw new DataTransformException("%s contains the unsupported type %s: only maps, lists, strings, numbers,"
                        .formatted(what, value.getClass().getName())
                + " booleans and null are JSON values");
    }

    /**
     * Writes a value as compact JSON.
     *
     * @param value a result of JSONata evaluation or of a Jackson parse; JSONata's null marker is JSON {@code null}
     * @throws IOException with a {@link LimitIOException} when the writer stops the output
     */
    void write(Object value, BoundedWriter out) throws IOException {
        try (JsonGenerator generator = mapper.getFactory().createGenerator(out)) {
            generator.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
            write(generator, value, 0);
            generator.flush();
        }
    }

    /** Writes a tree node as compact JSON. */
    void write(JsonNode node, BoundedWriter out) throws IOException {
        try (JsonGenerator generator = mapper.getFactory().createGenerator(out)) {
            generator.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
            mapper.writeTree(generator, node);
            generator.flush();
        }
    }

    private void write(JsonGenerator generator, Object value, int depth) throws IOException {
        if (depth > MAX_NESTING) {
            throw new LimitIOException(
                    new DataTransformException("The result is nested deeper than %d levels".formatted(MAX_NESTING)));
        }
        if (value == null || value == Jsonata.NULL_VALUE) {
            generator.writeNull();
        } else if (value instanceof CharSequence text) {
            generator.writeString(text.toString());
        } else if (value instanceof Boolean flag) {
            generator.writeBoolean(flag);
        } else if (value instanceof Integer
                || value instanceof Long
                || value instanceof Short
                || value instanceof Byte) {
            generator.writeNumber(((Number) value).longValue());
        } else if (value instanceof BigInteger big) {
            generator.writeNumber(big);
        } else if (value instanceof BigDecimal decimal) {
            generator.writeNumber(decimal);
        } else if (value instanceof Double || value instanceof Float) {
            writeDouble(generator, ((Number) value).doubleValue());
        } else if (value instanceof Map<?, ?> map) {
            generator.writeStartObject();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof CharSequence key)) {
                    throw new LimitIOException(
                            new DataTransformException("The result has a map key that is not a string"));
                }
                generator.writeFieldName(key.toString());
                write(generator, entry.getValue(), depth + 1);
            }
            generator.writeEndObject();
        } else if (value instanceof Iterable<?> items) {
            generator.writeStartArray();
            for (Object item : items) {
                write(generator, item, depth + 1);
            }
            generator.writeEndArray();
        } else if (value instanceof JsonNode node) {
            mapper.writeTree(generator, node);
        } else {
            throw new LimitIOException(new DataTransformException(
                    "The result has the type %s, which is not a JSON value (a function cannot be a result)"
                            .formatted(value.getClass().getName())));
        }
    }

    private static void writeDouble(JsonGenerator generator, double number) throws IOException {
        if (Double.isNaN(number) || Double.isInfinite(number)) {
            throw new LimitIOException(
                    new DataTransformException("The result contains a number that JSON cannot hold"));
        }
        if (number == Math.rint(number) && Math.abs(number) < MAX_SAFE_INTEGER) {
            generator.writeNumber((long) number);
        } else {
            generator.writeNumber(number);
        }
    }
}
