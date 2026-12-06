/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.incidentnotifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The timeout bounds the whole exchange: a server that sends the headers and stalls the body cannot hold the caller. */
@Timeout(60)
class HttpJsonPosterBodyTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    @ParameterizedTest
    @ValueSource(ints = {200, 500})
    void aBodyThatStallsAfterTheHeadersFailsWithinTheTimeout(int status) throws Exception {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            HttpJsonPoster poster = new HttpJsonPoster(TIMEOUT);
            long start = System.nanoTime();

            assertThatThrownBy(() -> poster.post(URI.create(server.url("/stall/" + status)), Map.of(), "{}"))
                    .isInstanceOf(HttpTimeoutException.class)
                    .hasMessageContaining("500 ms");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    @Test
    void aNormalAnswerStillWorks() throws Exception {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            HttpJsonPoster poster = new HttpJsonPoster(TIMEOUT);

            assertThatCode(() -> poster.post(URI.create(server.url("/ok")), Map.of(), "{}"))
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void anAnswerThatCompletesAtTheDeadlineIsReturnedNotDiscarded() throws Exception {
        assertThat(HttpJsonPoster.awaitWithin(new ExchangeRaces.CompletesAtTheDeadline(null), Duration.ofMillis(50))
                        .body())
                .isEqualTo("done");
    }

    @Test
    void aFailureThatArrivesAtTheDeadlineIsReportedNotReplacedByATimeout() {
        IOException failure = new IOException("connection reset");
        assertThatThrownBy(() -> HttpJsonPoster.awaitWithin(
                        new ExchangeRaces.CompletesAtTheDeadline(failure), Duration.ofMillis(50)))
                .isSameAs(failure);
    }

    @Test
    void anExchangeThatNeverCompletesIsCancelledAtTheDeadline() {
        CompletableFuture<HttpResponse<String>> never = new CompletableFuture<>();
        assertThatThrownBy(() -> HttpJsonPoster.awaitWithin(never, Duration.ofMillis(50)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("50 ms");
        assertThat(never.isCancelled()).isTrue();
    }

    @Test
    void aRuntimeFailureOfTheExchangeReachesTheCallerAsAnIoExceptionLikeHttpClientSend() {
        RuntimeException failure = new IllegalStateException("body handler failed");
        CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(failure);

        assertThatThrownBy(() -> HttpJsonPoster.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasCause(failure);
    }
}
