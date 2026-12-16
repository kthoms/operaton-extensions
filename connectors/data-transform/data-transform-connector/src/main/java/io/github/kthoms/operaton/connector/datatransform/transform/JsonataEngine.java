/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import com.dashjoin.jsonata.JException;
import com.dashjoin.jsonata.Jsonata;
import java.io.IOException;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * JSONata expressions on JSON values with the JSONata library for the JVM (Dashjoin {@code jsonata-java}). Every
 * evaluation runs inside the library's own time and recursion guard. Stateless: an expression is parsed and a frame
 * created per call.
 */
final class JsonataEngine {

    private static final Pattern BINDING_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private final Settings settings;
    private final JsonCodec codec;

    JsonataEngine(Settings settings, JsonCodec codec) {
        this.settings = settings;
        this.codec = codec;
    }

    /**
     * @param input the JSON document as a JSON-compatible Java value (see {@link JsonCodec#toJsonata})
     */
    Result evaluate(
            String expression, Object input, Map<String, Object> bindings, ResultFormat format, Deadline deadline) {
        Jsonata compiled = parse(expression);
        compiled.setOutputConvertNulls(false);
        Jsonata.Frame frame = compiled.createFrame();
        guard(frame, deadline);
        for (Map.Entry<String, Object> binding : bindings.entrySet()) {
            if (!BINDING_NAME.matcher(binding.getKey()).matches()) {
                throw new DataTransformException(
                        "The binding name '%s' is not a JSONata variable name (letters, digits and underscore)"
                                .formatted(binding.getKey()));
            }
            frame.bind(binding.getKey(), codec.toJsonata(binding.getValue(), "The binding '" + binding.getKey() + "'"));
        }
        Object value;
        try {
            value = compiled.evaluate(input, frame);
        } catch (JException e) {
            throw failure(e);
        } catch (DataTransformException e) {
            throw e;
        } catch (RuntimeException e) {
            // the library lets some failures escape as plain Java exceptions whose messages quote the data
            throw DataTransformException.libraryFailure(
                    "JSONata evaluation failed (%s)".formatted(e.getClass().getSimpleName()), e);
        } catch (StackOverflowError e) {
            throw new DataTransformException(
                    "The expression nests too deeply (stack overflow): the maxRecursionDepth is %d"
                            .formatted(settings.maxRecursionDepth()));
        }
        if (value == null) {
            return Result.notFound();
        }
        BoundedWriter out = BoundedWriter.forResult(settings, deadline);
        try {
            codec.write(value, out);
        } catch (IOException e) {
            throw LimitIOException.find(e) != null
                    ? LimitIOException.find(e)
                    : DataTransformException.libraryFailure("The result cannot be written as JSON", e);
        }
        String json = out.text();
        return new Result(format == ResultFormat.JSON ? json : codec.parse(json), true, out.bytes());
    }

    /**
     * The library's timebox, extended: time, nesting depth and the size of every intermediate string or list are
     * checked at every evaluation step, so an expression that doubles a string cannot allocate more than the output
     * limit in one value. (The library itself caps {@code $pad} and the range operator.) A single native step, such as
     * a regular expression, is not interrupted.
     */
    private void guard(Jsonata.Frame frame, Deadline deadline) {
        int[] depth = {0};
        frame.setEvaluateEntryCallback((expr, input, env) -> {
            if (env.isParallelCall) {
                return;
            }
            if (++depth[0] > settings.maxRecursionDepth()) {
                throw new DataTransformException(
                        "The expression nests deeper than the limit of %d (maxRecursionDepth): check for a recursion that does not end"
                                .formatted(settings.maxRecursionDepth()));
            }
            deadline.check();
        });
        frame.setEvaluateExitCallback((expr, input, env, result) -> {
            if (env.isParallelCall) {
                return;
            }
            depth[0]--;
            deadline.check();
            int size = result instanceof CharSequence text
                    ? text.length()
                    : result instanceof java.util.Collection<?> items ? items.size() : 0;
            if (size > settings.maxOutputBytes()) {
                throw new DataTransformException(
                        "An intermediate value is larger than the limit of %d bytes (maxOutputSize)"
                                .formatted(settings.maxOutputBytes()));
            }
        });
    }

    private Jsonata parse(String expression) {
        try {
            return Jsonata.jsonata(expression);
        } catch (JException e) {
            throw failure(e);
        }
    }

    /**
     * The failure for a JSONata error. A syntax error (code S....) names its position and the library's message,
     * which quotes the expression, not data. A runtime error names only its code and position, because the library's
     * message can quote data values; the full message goes to the engine log at DEBUG.
     */
    private DataTransformException failure(JException e) {
        String code = e.getError() == null ? "" : e.getError();
        String position = e.getLocation() >= 0 ? " at position %d".formatted(e.getLocation()) : "";
        if (code.matches("S\\d{4}")) {
            return DataTransformException.libraryFailure(
                    "JSONata syntax error %s%s: %s".formatted(code, position, XmlSupport.shorten(e.getMessage())), e);
        }
        return DataTransformException.libraryFailure(
                "JSONata evaluation failed with error %s%s (error codes: https://docs.jsonata.org/embedding-extending#error-codes)"
                        .formatted(code.isEmpty() ? "without a code" : code, position),
                e);
    }
}
