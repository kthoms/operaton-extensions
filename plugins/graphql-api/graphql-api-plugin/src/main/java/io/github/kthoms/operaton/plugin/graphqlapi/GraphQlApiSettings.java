/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import java.util.Set;

/**
 * The limits of the API.
 *
 * @param defaultPageSize page size when a query gives no {@code maxResults}
 * @param maxPageSize largest {@code maxResults} a query may ask for; more is rejected. A nested list field
 *     (for example {@code ProcessInstance.tasks}) that has more rows than this fails the operation
 * @param maxQueryDepth deepest selection nesting an operation may have; deeper operations are rejected
 *     before any engine query runs
 * @param maxQueryComplexity highest estimated cost of an operation: every field counts 1, a list field
 *     multiplies the cost of its sub-selection by its {@code maxResults} (nested list fields without
 *     paging arguments count {@link #NESTED_LIST_ROWS} rows); more is rejected before any engine query runs
 * @param allowedObjectTypes class names ({@code objectTypeName}) an OBJECT variable may be set with; empty
 *     rejects OBJECT input. Java serialization is never accepted
 */
public record GraphQlApiSettings(
        int defaultPageSize,
        int maxPageSize,
        int maxQueryDepth,
        int maxQueryComplexity,
        Set<String> allowedObjectTypes) {

    public static final int DEFAULT_PAGE_SIZE = 100;
    public static final int MAX_PAGE_SIZE = 1000;
    public static final int MAX_QUERY_DEPTH = 15;
    public static final int MAX_QUERY_COMPLEXITY = 5000;

    /** Rows a nested list field counts in the complexity estimate. */
    public static final int NESTED_LIST_ROWS = 10;

    public GraphQlApiSettings {
        if (defaultPageSize < 1) {
            throw new IllegalArgumentException("defaultPageSize must be at least 1 but is " + defaultPageSize);
        }
        if (maxPageSize < defaultPageSize) {
            throw new IllegalArgumentException("maxPageSize (" + maxPageSize
                    + ") must not be smaller than defaultPageSize (" + defaultPageSize + ")");
        }
        if (maxQueryDepth < 1) {
            throw new IllegalArgumentException("maxQueryDepth must be at least 1 but is " + maxQueryDepth);
        }
        if (maxQueryComplexity < 1) {
            throw new IllegalArgumentException("maxQueryComplexity must be at least 1 but is " + maxQueryComplexity);
        }
        allowedObjectTypes = Set.copyOf(allowedObjectTypes);
    }

    /** Paging limits with the default query limits and no OBJECT variable input. */
    public GraphQlApiSettings(int defaultPageSize, int maxPageSize) {
        this(defaultPageSize, maxPageSize, MAX_QUERY_DEPTH, MAX_QUERY_COMPLEXITY, Set.of());
    }

    public static GraphQlApiSettings defaults() {
        return new GraphQlApiSettings(DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE);
    }
}
