/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.internal;

import graphql.analysis.FieldComplexityCalculator;
import graphql.analysis.MaxQueryComplexityInstrumentation;
import graphql.analysis.MaxQueryDepthInstrumentation;
import graphql.execution.instrumentation.ChainedInstrumentation;
import graphql.execution.instrumentation.Instrumentation;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLTypeUtil;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiSettings;
import java.util.List;

/** The depth and complexity limits as graphql-java instrumentation: they reject an operation before it runs. */
public final class QueryLimits {

    private QueryLimits() {}

    public static Instrumentation instrumentation(GraphQlApiSettings settings) {
        return new ChainedInstrumentation(List.of(
                new MaxQueryDepthInstrumentation(settings.maxQueryDepth()),
                new MaxQueryComplexityInstrumentation(settings.maxQueryComplexity(), calculator(settings))));
    }

    static FieldComplexityCalculator calculator(GraphQlApiSettings settings) {
        return (environment, childComplexity) -> {
            GraphQLFieldDefinition field = environment.getFieldDefinition();
            // introspection is bounded by the schema, not by the data
            if (field.getName().startsWith("__")
                    || environment.getParentType().getName().startsWith("__")
                    || !GraphQLTypeUtil.isList(GraphQLTypeUtil.unwrapNonNull(field.getType()))) {
                return saturate(1L + childComplexity);
            }
            long rows = GraphQlApiSettings.NESTED_LIST_ROWS;
            if (field.getArgument("maxResults") != null) {
                Object requested = environment.getArguments().get("maxResults");
                rows = requested instanceof Number n ? n.longValue() : settings.defaultPageSize();
                // an out of range value is rejected by the data fetcher; estimate it at the limit
                rows = Math.max(1, Math.min(rows, settings.maxPageSize()));
            }
            return saturate(1L + rows * Math.max(childComplexity, 1));
        };
    }

    private static int saturate(long value) {
        return (int) Math.min(value, Integer.MAX_VALUE);
    }
}
