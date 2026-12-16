/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Evaluates JSONata and JSON Pointer expressions on JSON and XSLT stylesheets and XPath expressions on XML, within the
 * limits of its {@link Settings}. Inputs are plain data: JSON text or bytes (a {@code String} or {@code byte[]}), or for
 * JSON also a JSON-compatible Java value (maps, lists, strings, numbers, booleans, {@code null}); XML text or bytes.
 *
 * <p>Thread-safe: immutable apart from the stateless engines it holds; every call builds its own processors.
 */
public final class DataTransformService {

    private final Settings settings;
    private final LongSupplier nanoClock;
    private final JsonCodec codec;
    private final JsonataEngine jsonata;
    private final XsltEngine xslt;
    private final XPathEngine xpath;

    public DataTransformService(Settings settings) {
        this(settings, System::nanoTime);
    }

    DataTransformService(Settings settings, LongSupplier nanoClock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.nanoClock = nanoClock;
        this.codec = new JsonCodec(settings);
        this.jsonata = new JsonataEngine(settings, codec);
        this.xslt = new XsltEngine(settings);
        this.xpath = new XPathEngine(settings);
    }

    /** A service with the default limits. */
    public static DataTransformService withDefaults() {
        return new DataTransformService(Settings.defaults());
    }

    public Settings settings() {
        return settings;
    }

    /**
     * Evaluates a JSONata expression.
     *
     * @param input JSON text or bytes, or a JSON-compatible Java value
     * @param bindings values for the variables {@code $name} of the expression
     * @throws DataTransformException for invalid input, a syntax or runtime error of the expression or an exceeded
     *     limit
     */
    public Result jsonata(String expression, Object input, Map<String, Object> bindings, ResultFormat format) {
        requireText(expression, "The expression");
        Deadline deadline = new Deadline(nanoClock, settings.maxEvaluationMillis());
        Object data = input instanceof String || input instanceof byte[] ? codec.parse(boundedInput(input)) : input;
        if (data == null) {
            throw new DataTransformException("The input is the JSON value null: there is no document to evaluate");
        }
        return jsonata.evaluate(expression, codec.toJsonata(data, "The input"), bindings, format, deadline);
    }

    /**
     * Applies an XSLT 1.0 stylesheet.
     *
     * @param input XML text or bytes
     * @param parameters values for the stylesheet's {@code xsl:param}s (strings, numbers, booleans)
     * @return the output of the stylesheet as text
     * @throws DataTransformException for invalid input or stylesheet, a forbidden construct (external entity,
     *     extension function, external resource) or an exceeded limit
     */
    public Result xslt(String stylesheet, Object input, Map<String, Object> parameters) {
        requireText(stylesheet, "The stylesheet");
        Deadline deadline = new Deadline(nanoClock, settings.maxEvaluationMillis());
        return xslt.transform(stylesheet, boundedInput(requireXml(input)), parameters, deadline);
    }

    /**
     * Evaluates an XPath 1.0 expression.
     *
     * @param input XML text or bytes
     * @param namespaces prefix to namespace URI for the prefixes the expression uses
     * @param bindings values for the variables {@code $name} of the expression (strings, numbers, booleans)
     */
    public Result xpath(
            String expression,
            Object input,
            XPathResultType type,
            Map<String, String> namespaces,
            Map<String, Object> bindings) {
        requireText(expression, "The expression");
        Deadline deadline = new Deadline(nanoClock, settings.maxEvaluationMillis());
        return xpath.evaluate(expression, boundedInput(requireXml(input)), type, namespaces, bindings, deadline);
    }

    /**
     * Selects a value of a JSON document with a JSON Pointer (RFC 6901).
     *
     * @param pointer the empty string (the whole document) or a string of {@code /}-separated reference tokens
     * @param input JSON text or bytes, or a JSON-compatible Java value
     * @throws DataTransformException for invalid input or pointer or an exceeded limit
     */
    public Result jsonPointer(String pointer, Object input, ResultFormat format) {
        if (pointer == null) {
            throw new DataTransformException("The pointer is required");
        }
        requireSize(pointer, "The pointer");
        Deadline deadline = new Deadline(nanoClock, settings.maxEvaluationMillis());
        JsonPointer compiled;
        try {
            compiled = JsonPointer.compile(pointer);
        } catch (IllegalArgumentException e) {
            throw DataTransformException.libraryFailure(
                    "The pointer is not a JSON Pointer (RFC 6901): it must be empty or start with '/'", e);
        }
        Object source = input instanceof String || input instanceof byte[] ? boundedInput(input) : serialize(input);
        JsonNode node = codec.tree(source).at(compiled);
        if (node.isMissingNode()) {
            return Result.notFound();
        }
        BoundedWriter out = BoundedWriter.forResult(settings, deadline);
        try {
            codec.write(node, out);
        } catch (IOException e) {
            throw wrapWriteFailure(e);
        }
        String json = out.text();
        return new Result(format == ResultFormat.JSON ? json : codec.parse(json), true, out.bytes());
    }

    private String serialize(Object value) {
        Deadline deadline = new Deadline(nanoClock, settings.maxEvaluationMillis());
        BoundedWriter out = new BoundedWriter(settings.maxInputBytes(), "The input", "maxInputSize", deadline);
        try {
            codec.write(codec.toJsonata(value, "The input"), out);
        } catch (IOException e) {
            throw wrapWriteFailure(e);
        }
        return out.text();
    }

    private static DataTransformException wrapWriteFailure(IOException e) {
        DataTransformException limit = LimitIOException.find(e);
        return limit != null ? limit : DataTransformException.libraryFailure("The JSON cannot be written", e);
    }

    private static Object requireXml(Object input) {
        if (!(input instanceof String) && !(input instanceof byte[])) {
            throw new DataTransformException("The XML input must be text or bytes, got %s"
                    .formatted(input == null ? "null" : input.getClass().getName()));
        }
        return input;
    }

    /** The text or bytes, if within {@code maxInputSize}. */
    private Object boundedInput(Object input) {
        long bytes = input instanceof byte[] array ? array.length : utf8Length((String) input);
        if (bytes > settings.maxInputBytes()) {
            throw new DataTransformException("The input is larger than the limit of %d bytes (maxInputSize)"
                    .formatted(settings.maxInputBytes()));
        }
        return input;
    }

    private void requireText(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new DataTransformException("%s is required and must not be blank".formatted(what));
        }
        requireSize(text, what);
    }

    private void requireSize(String text, String what) {
        if (utf8Length(text) > settings.maxExpressionBytes()) {
            throw new DataTransformException("%s is larger than the limit of %d bytes (maxExpressionSize)"
                    .formatted(what, settings.maxExpressionBytes()));
        }
    }

    private static long utf8Length(String text) {
        long bytes = 0;
        for (int i = 0; i < text.length(); i++) {
            bytes += BoundedWriter.utf8Length(text.charAt(i));
        }
        return bytes;
    }
}
