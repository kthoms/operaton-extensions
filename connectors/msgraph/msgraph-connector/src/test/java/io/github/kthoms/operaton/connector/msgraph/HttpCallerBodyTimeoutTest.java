/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The request timeout bounds the whole exchange: a server that sends the headers and stalls the body cannot hold the caller. */
@Timeout(60)
class HttpCallerBodyTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    private static HttpRequest get(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build();
    }

    private static HttpCaller caller() {
        return new HttpCaller("Graph test", new GraphAccountConfig(), duration -> {});
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 500})
    void aBodyThatStallsAfterTheHeadersFailsWithinTheTimeout(int status) {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            HttpRequest request = get(server.url("/stall/" + status));
            long start = System.nanoTime();

            // not idempotent: an I/O failure is not retried, the timeout reaches the caller at once
            assertThatThrownBy(() -> caller().send(request, false, 1024))
                    .isInstanceOf(GraphException.class)
                    .hasMessageContaining("Cannot call Graph test: HttpTimeoutException");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    @Test
    void aNormalAnswerStillWorksAndTheCapStillApplies() {
        try (StalledBodyServer server = new StalledBodyServer("{\"ok\":true}")) {
            HttpCaller.Raw raw = caller().send(get(server.url("/ok")), false, 1024);
            assertThat(raw.status()).isEqualTo(200);
            assertThat(new String(raw.body())).isEqualTo("{\"ok\":true}");

            assertThatThrownBy(() -> caller().send(get(server.url("/big/5000")), false, 1024))
                    .isInstanceOf(GraphException.class)
                    .hasMessageContaining("is larger than the allowed 1024 bytes");
            assertThat(caller().send(get(server.url("/big/1024")), false, 1024).body())
                    .hasSize(1024);
        }
    }

    @Test
    void anAnswerThatCompletesAtTheDeadlineIsReturnedNotDiscarded() throws Exception {
        assertThat(HttpCaller.awaitWithin(new ExchangeRaces.CompletesAtTheDeadline(null), Duration.ofMillis(50))
                        .body())
                .isEqualTo("done");
    }

    @Test
    void aFailureThatArrivesAtTheDeadlineIsReportedNotReplacedByATimeout() {
        IOException failure = new IOException("connection reset");
        assertThatThrownBy(() -> HttpCaller.awaitWithin(
                        new ExchangeRaces.CompletesAtTheDeadline(failure), Duration.ofMillis(50)))
                .isSameAs(failure);
    }

    @Test
    void anExchangeThatNeverCompletesIsCancelledAtTheDeadline() {
        CompletableFuture<HttpResponse<String>> never = new CompletableFuture<>();
        assertThatThrownBy(() -> HttpCaller.awaitWithin(never, Duration.ofMillis(50)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("50 ms");
        assertThat(never.isCancelled()).isTrue();
    }

    @Test
    void aRuntimeFailureOfTheExchangeReachesTheCallerAsAnIoExceptionLikeHttpClientSend() {
        RuntimeException failure = new IllegalStateException("body handler failed");
        CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(failure);

        assertThatThrownBy(() -> HttpCaller.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasCause(failure);
    }
}
