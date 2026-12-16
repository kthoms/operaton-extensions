/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * The limits and switches of one engine's transformations. Immutable; validated on construction.
 *
 * @param maxInputBytes the largest input document in bytes (UTF-8 for text)
 * @param maxOutputBytes the largest result in bytes (UTF-8 of its text or JSON)
 * @param maxExpressionBytes the largest expression, XPath, pointer or stylesheet in bytes (UTF-8)
 * @param maxEvaluationMillis the longest evaluation in milliseconds
 * @param maxRecursionDepth the deepest nesting of evaluation steps of a JSONata expression
 * @param stringVariableLimit the longest result text stored as a string variable; longer text becomes a JSON object
 *     value (1 to 4000)
 * @param expressionSources where expressions and stylesheets may come from; at least one
 */
public record Settings(
        long maxInputBytes,
        long maxOutputBytes,
        int maxExpressionBytes,
        long maxEvaluationMillis,
        int maxRecursionDepth,
        int stringVariableLimit,
        Set<ExpressionSource> expressionSources) {

    public static final long DEFAULT_MAX_INPUT_BYTES = 5L * 1024 * 1024;
    public static final long DEFAULT_MAX_OUTPUT_BYTES = 5L * 1024 * 1024;
    public static final int DEFAULT_MAX_EXPRESSION_BYTES = 256 * 1024;
    public static final long DEFAULT_MAX_EVALUATION_MILLIS = 10_000L;
    public static final int DEFAULT_MAX_RECURSION_DEPTH = 250;
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    public static final Set<ExpressionSource> DEFAULT_EXPRESSION_SOURCES =
            Collections.unmodifiableSet(EnumSet.of(ExpressionSource.INLINE, ExpressionSource.DEPLOYMENT));

    /** The largest {@code maxRecursionDepth}: deeper nesting risks the Java stack of a job thread. */
    public static final int MAX_RECURSION_DEPTH_LIMIT = 1_000;

    /** The largest {@code stringVariableLimit}: the width of the text column on every database but Oracle. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4_000;

    private static final long MAX_BYTES_LIMIT = Integer.MAX_VALUE - 8L;
    private static final long MAX_MILLIS_LIMIT = 3_600_000L;

    /**
     * @throws IllegalArgumentException when a limit is outside its bounds or no expression source is enabled
     */
    public Settings {
        if (maxInputBytes < 1 || maxInputBytes > MAX_BYTES_LIMIT) {
            throw new IllegalArgumentException(
                    "maxInputBytes must be between 1 and %d, got %d".formatted(MAX_BYTES_LIMIT, maxInputBytes));
        }
        if (maxOutputBytes < 1 || maxOutputBytes > MAX_BYTES_LIMIT) {
            throw new IllegalArgumentException(
                    "maxOutputBytes must be between 1 and %d, got %d".formatted(MAX_BYTES_LIMIT, maxOutputBytes));
        }
        if (maxExpressionBytes < 1 || maxExpressionBytes > 16 * 1024 * 1024) {
            throw new IllegalArgumentException("maxExpressionBytes must be between 1 and %d, got %d"
                    .formatted(16 * 1024 * 1024, maxExpressionBytes));
        }
        if (maxEvaluationMillis < 1 || maxEvaluationMillis > MAX_MILLIS_LIMIT) {
            throw new IllegalArgumentException("maxEvaluationMillis must be between 1 and %d (one hour), got %d"
                    .formatted(MAX_MILLIS_LIMIT, maxEvaluationMillis));
        }
        if (maxRecursionDepth < 1 || maxRecursionDepth > MAX_RECURSION_DEPTH_LIMIT) {
            throw new IllegalArgumentException("maxRecursionDepth must be between 1 and %d, got %d"
                    .formatted(MAX_RECURSION_DEPTH_LIMIT, maxRecursionDepth));
        }
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new IllegalArgumentException(
                    ("stringVariableLimit must be between 1 and %d, got %d: the engine stores a string variable in"
                                    + " ACT_RU_VARIABLE.TEXT_, 2000 characters on Oracle and 4000 on the other databases")
                            .formatted(MAX_STRING_VARIABLE_LIMIT, stringVariableLimit));
        }
        if (expressionSources == null || expressionSources.isEmpty()) {
            throw new IllegalArgumentException(
                    "expressionSources must name at least one of inline, deployment, variable");
        }
        expressionSources = Collections.unmodifiableSet(EnumSet.copyOf(expressionSources));
    }

    public static Settings defaults() {
        return new Settings(
                DEFAULT_MAX_INPUT_BYTES,
                DEFAULT_MAX_OUTPUT_BYTES,
                DEFAULT_MAX_EXPRESSION_BYTES,
                DEFAULT_MAX_EVALUATION_MILLIS,
                DEFAULT_MAX_RECURSION_DEPTH,
                DEFAULT_STRING_VARIABLE_LIMIT,
                DEFAULT_EXPRESSION_SOURCES);
    }
}
