/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlContextKeys;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.util.LinkedMultiValueMap;
import reactor.core.publisher.Mono;

class GraphQlApiInterceptorTest {

    private static final AuthenticatedUser CUSTOM = new AuthenticatedUser("custom", List.of(), List.of());
    private static final AuthenticatedUser BUILT_IN = new AuthenticatedUser("built-in", List.of(), List.of());

    private static WebGraphQlRequest request(String query) {
        return new WebGraphQlRequest(
                URI.create("http://localhost/graphql"),
                new HttpHeaders(),
                new LinkedMultiValueMap<>(),
                null,
                Map.of(),
                Map.of("query", query),
                "1",
                Locale.ENGLISH);
    }

    @Test
    void aRequestNobodyAuthenticatedIsAnsweredUnauthorizedAndNeverReachesTheChain() {
        GraphQlApiInterceptor interceptor = new GraphQlApiInterceptor(List.of(r -> Optional.empty()), List.of());
        AtomicReference<WebGraphQlRequest> reached = new AtomicReference<>();

        var response = interceptor
                .intercept(request("{ __schema { types { name } } }"), r -> {
                    reached.set(r);
                    return Mono.empty();
                })
                .block();

        assertThat(reached.get())
                .as("the chain (parsing, validation, execution) is not called")
                .isNull();
        assertThat(response.getExecutionResult().<Object>getData()).isNull();
        assertThat(response.getExecutionResult().getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getErrorType().toString()).isEqualTo("UNAUTHORIZED");
            assertThat(e.getMessage()).isEqualTo("no authenticated user: the request was not authenticated");
        });
    }

    @Test
    void userAuthenticatorsAreAskedBeforeTheBuiltInOnesAndTheUserLandsInTheContext() {
        GraphQlApiInterceptor interceptor =
                new GraphQlApiInterceptor(List.of(r -> Optional.of(CUSTOM)), List.of(r -> Optional.of(BUILT_IN)));
        AtomicReference<WebGraphQlRequest> reached = new AtomicReference<>();

        interceptor
                .intercept(request("{ processDefinitions { key } }"), r -> {
                    reached.set(r);
                    return Mono.empty();
                })
                .block();

        assertThat(reached.get()
                        .toExecutionInput()
                        .getGraphQLContext()
                        .<AuthenticatedUser>get(GraphQlContextKeys.AUTHENTICATED_USER))
                .isEqualTo(CUSTOM);
    }

    @Test
    void theBuiltInAuthenticatorsApplyWhenNoUserAuthenticatorKnowsTheRequest() {
        GraphQlApiInterceptor interceptor =
                new GraphQlApiInterceptor(List.of(r -> Optional.empty()), List.of(r -> Optional.of(BUILT_IN)));

        assertThat(interceptor.authenticate(request("{ x }"))).hasValue(BUILT_IN);
    }
}
