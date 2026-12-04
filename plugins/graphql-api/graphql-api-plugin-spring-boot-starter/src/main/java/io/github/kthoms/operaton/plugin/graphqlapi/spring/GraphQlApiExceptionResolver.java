/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import graphql.ErrorClassification;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiErrorType;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiErrors;
import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter;
import org.springframework.graphql.execution.ErrorType;

/**
 * Turns the exceptions a caller can act on (see {@link GraphQlApiErrors}) into GraphQL errors with a type and the
 * message. Every other exception is logged under an error id and answered with that id only, never with its
 * message.
 */
final class GraphQlApiExceptionResolver extends DataFetcherExceptionResolverAdapter {

    @Override
    protected GraphQLError resolveToSingleError(Throwable ex, DataFetchingEnvironment env) {
        var type = GraphQlApiErrors.classify(ex);
        if (type.isEmpty()) {
            return GraphqlErrorBuilder.newError(env)
                    .errorType(ErrorType.INTERNAL_ERROR)
                    .message(GraphQlApiErrors.logUnexpected(ex))
                    .build();
        }
        return GraphqlErrorBuilder.newError(env)
                .errorType(classification(type.get()))
                .message(GraphQlApiErrors.message(ex, type.get()))
                .build();
    }

    private static ErrorClassification classification(GraphQlApiErrorType type) {
        return switch (type) {
            case UNAUTHORIZED -> ErrorType.UNAUTHORIZED;
            case FORBIDDEN -> ErrorType.FORBIDDEN;
            case BAD_REQUEST -> ErrorType.BAD_REQUEST;
            case INTERNAL_ERROR -> ErrorType.INTERNAL_ERROR;
            case CONFLICT -> type;
        };
    }
}
