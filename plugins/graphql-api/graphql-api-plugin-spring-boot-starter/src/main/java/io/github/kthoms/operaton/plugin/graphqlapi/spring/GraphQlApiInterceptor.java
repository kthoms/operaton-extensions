/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import graphql.ExecutionResult;
import graphql.GraphqlErrorBuilder;
import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlContextKeys;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.graphql.server.WebGraphQlInterceptor;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.graphql.support.DefaultExecutionGraphQlResponse;
import reactor.core.publisher.Mono;

/**
 * Puts the authenticated user into the GraphQL context. The user-declared authenticators are asked first (in
 * their order), then the built-in ones; a request nobody authenticates is answered with UNAUTHORIZED without
 * being parsed, validated or executed.
 */
final class GraphQlApiInterceptor implements WebGraphQlInterceptor {

    private final List<GraphQlAuthenticator> userAuthenticators;
    private final List<BuiltInAuthenticator> builtInAuthenticators;

    GraphQlApiInterceptor(
            List<GraphQlAuthenticator> userAuthenticators, List<BuiltInAuthenticator> builtInAuthenticators) {
        this.userAuthenticators = List.copyOf(userAuthenticators);
        this.builtInAuthenticators = List.copyOf(builtInAuthenticators);
    }

    Optional<AuthenticatedUser> authenticate(WebGraphQlRequest request) {
        for (GraphQlAuthenticator authenticator : userAuthenticators) {
            Optional<AuthenticatedUser> user = authenticator.authenticate(request);
            if (user.isPresent()) {
                return user;
            }
        }
        for (BuiltInAuthenticator authenticator : builtInAuthenticators) {
            Optional<AuthenticatedUser> user = authenticator.authenticate(request);
            if (user.isPresent()) {
                return user;
            }
        }
        return Optional.empty();
    }

    @Override
    public Mono<WebGraphQlResponse> intercept(WebGraphQlRequest request, Chain chain) {
        Optional<AuthenticatedUser> user = authenticate(request);
        if (user.isEmpty()) {
            ExecutionResult result = ExecutionResult.newExecutionResult()
                    .addError(GraphqlErrorBuilder.newError()
                            .errorType(ErrorType.UNAUTHORIZED)
                            .message("no authenticated user: the request was not authenticated")
                            .build())
                    .build();
            return Mono.just(
                    new WebGraphQlResponse(new DefaultExecutionGraphQlResponse(request.toExecutionInput(), result)));
        }
        request.configureExecutionInput(
                (input, builder) -> builder.graphQLContext(Map.of(GraphQlContextKeys.AUTHENTICATED_USER, user.get()))
                        .build());
        return chain.next(request);
    }
}
