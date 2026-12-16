/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.identityscim.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.identityscim.ScimIdentityProviderPlugin;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.operaton.bpm.engine.impl.identity.IdentityProviderException;

/** The request timeout bounds the whole exchange: a server that sends the headers and stalls the body cannot hold the caller. */
@Timeout(60)
class ScimBodyTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    private static ScimHttpClient scim(String base) {
        ScimIdentityProviderPlugin plugin = new ScimIdentityProviderPlugin();
        plugin.setBaseUrl(base);
        plugin.setAuthenticationType("none");
        plugin.setRequestTimeoutMillis(TIMEOUT.toMillis());
        return ScimHttpClient.create(plugin.validate(), System::nanoTime);
    }

    @Test
    void aScimAnswerWhoseBodyStallsFailsWithinTheTimeout() {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            ScimHttpClient client = scim(server.url("/stall"));
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.resource("/Users", "u-1"))
                    .isInstanceOf(IdentityProviderException.class)
                    .hasMessageContaining("HttpTimeoutException")
                    .hasMessageContaining("500 ms");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    @Test
    void aTokenEndpointAnswerWhoseBodyStallsFailsWithinTheTimeout() {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            HttpClient http = HttpClient.newHttpClient();
            long start = System.nanoTime();

            assertThatThrownBy(() -> TokenEndpoint.post(http, server.url("/stall/401"), Map.of("a", "b"), TIMEOUT))
                    .isInstanceOf(IdentityProviderException.class)
                    .hasMessageContaining("HttpTimeoutException")
                    .hasMessageContaining("500 ms");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    @Test
    void normalAnswersStillWork() {
        try (StalledBodyServer server = new StalledBodyServer("{\"userName\":\"alice\"}")) {
            assertThat(scim(server.url("/ok"))
                            .resource("/Users", "alice")
                            .path("userName")
                            .asText())
                    .isEqualTo("alice");
            assertThat(TokenEndpoint.post(HttpClient.newHttpClient(), server.url("/ok"), Map.of("a", "b"), TIMEOUT)
                            .text("userName"))
                    .isEqualTo("alice");
        }
    }

    @Test
    void anAnswerThatCompletesAtTheDeadlineIsReturnedNotDiscardedInScimHttpClient() throws Exception {
        assertThat(ScimHttpClient.awaitWithin(new ExchangeRaces.CompletesAtTheDeadline(null), Duration.ofMillis(50))
                        .body())
                .isEqualTo("done");
    }

    @Test
    void aFailureThatArrivesAtTheDeadlineIsReportedNotReplacedByATimeoutInScimHttpClient() {
        IOException failure = new IOException("connection reset");
        assertThatThrownBy(() -> ScimHttpClient.awaitWithin(
                        new ExchangeRaces.CompletesAtTheDeadline(failure), Duration.ofMillis(50)))
                .isSameAs(failure);
    }

    @Test
    void anExchangeThatNeverCompletesIsCancelledAtTheDeadlineInScimHttpClient() {
        CompletableFuture<HttpResponse<String>> never = new CompletableFuture<>();
        assertThatThrownBy(() -> ScimHttpClient.awaitWithin(never, Duration.ofMillis(50)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("50 ms");
        assertThat(never.isCancelled()).isTrue();
    }

    @Test
    void anAnswerThatCompletesAtTheDeadlineIsReturnedNotDiscardedInTokenEndpoint() throws Exception {
        assertThat(TokenEndpoint.awaitWithin(new ExchangeRaces.CompletesAtTheDeadline(null), Duration.ofMillis(50))
                        .body())
                .isEqualTo("done");
    }

    @Test
    void aFailureThatArrivesAtTheDeadlineIsReportedNotReplacedByATimeoutInTokenEndpoint() {
        IOException failure = new IOException("connection reset");
        assertThatThrownBy(() -> TokenEndpoint.awaitWithin(
                        new ExchangeRaces.CompletesAtTheDeadline(failure), Duration.ofMillis(50)))
                .isSameAs(failure);
    }

    @Test
    void anExchangeThatNeverCompletesIsCancelledAtTheDeadlineInTokenEndpoint() {
        CompletableFuture<HttpResponse<String>> never = new CompletableFuture<>();
        assertThatThrownBy(() -> TokenEndpoint.awaitWithin(never, Duration.ofMillis(50)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("50 ms");
        assertThat(never.isCancelled()).isTrue();
    }

    @Test
    void aRuntimeFailureOfTheExchangeReachesTheCallerAsAnIoExceptionLikeHttpClientSendInScimHttpClient() {
        RuntimeException failure = new IllegalStateException("body handler failed");
        CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(failure);

        assertThatThrownBy(() -> ScimHttpClient.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasCause(failure);
    }

    @Test
    void aRuntimeFailureOfTheExchangeReachesTheCallerAsAnIoExceptionLikeHttpClientSendInTokenEndpoint() {
        RuntimeException failure = new IllegalStateException("body handler failed");
        CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(failure);

        assertThatThrownBy(() -> TokenEndpoint.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasCause(failure);
    }
}
