/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import graphql.GraphqlErrorBuilder;
import graphql.execution.DataFetcherExceptionHandler;
import graphql.execution.DataFetcherExceptionHandlerParameters;
import graphql.execution.DataFetcherExceptionHandlerResult;
import java.util.concurrent.CompletableFuture;

/**
 * The data fetcher exception handler of the standalone {@link GraphQlApiPlugin#graphQl()}: user errors keep
 * their message and carry a {@link GraphQlApiErrorType}, everything else is answered with an error id
 * (see {@link GraphQlApiErrors}). The Spring Boot starter applies the same mapping.
 */
final class GraphQlApiExceptionHandler implements DataFetcherExceptionHandler {

    @Override
    public CompletableFuture<DataFetcherExceptionHandlerResult> handleException(
            DataFetcherExceptionHandlerParameters parameters) {
        Throwable ex = parameters.getException();
        var type = GraphQlApiErrors.classify(ex);
        GraphqlErrorBuilder<?> error = GraphqlErrorBuilder.newError(parameters.getDataFetchingEnvironment());
        if (type.isPresent()) {
            error.errorType(type.get()).message(GraphQlApiErrors.message(ex, type.get()));
        } else {
            error.errorType(GraphQlApiErrorType.INTERNAL_ERROR).message(GraphQlApiErrors.logUnexpected(ex));
        }
        return CompletableFuture.completedFuture(DataFetcherExceptionHandlerResult.newResult()
                .error(error.build())
                .build());
    }
}
