/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The read timeout bounds the whole exchange: an agent that sends the headers and stalls the body cannot hold the caller. */
@Timeout(60)
class A2aBodyTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    private static A2aService service(String agentUrl) {
        A2aConnection connection = new A2aConnection();
        connection.setUrl(agentUrl);
        connection.setReadTimeout(TIMEOUT);
        return new A2aService(
                Map.of("agent", connection),
                List.of(),
                Duration.ofSeconds(5),
                Duration.ofMillis(50),
                Duration.ZERO,
                2000,
                Clock.systemUTC());
    }

    @Test
    void anAgentCardWhoseBodyStallsFailsWithinTheTimeout() {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            A2aService service = service(server.url("/stall"));
            long start = System.nanoTime();

            assertThatThrownBy(() -> service.endpoint(service.resolve("agent", null)))
                    .isInstanceOf(A2aException.class)
                    .hasMessageContaining("Cannot reach the agent")
                    .hasMessageContaining("HttpTimeoutException")
                    .hasMessageContaining("500 ms");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    @Test
    void anAnswerAboveTheCapStillFailsLoudlyAndOneAtTheCapIsRead() {
        int cap = 16 * 1024 * 1024;
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            A2aService tooBig = service(server.url("/big/" + (cap + 1)));
            assertThatThrownBy(() -> tooBig.endpoint(tooBig.resolve("agent", null)))
                    .isInstanceOf(A2aException.class)
                    .hasMessageContaining("is larger than " + cap + " bytes");

            // exactly at the cap the body is accepted by the size check and then rejected as no JSON
            A2aService atCap = service(server.url("/big/" + cap));
            assertThatThrownBy(() -> atCap.endpoint(atCap.resolve("agent", null)))
                    .isInstanceOf(A2aException.class)
                    .hasMessageNotContaining("is larger than");
        }
    }

    @Test
    void anAnswerThatCompletesAtTheDeadlineIsReturnedNotDiscarded() throws Exception {
        assertThat(A2aService.awaitWithin(new ExchangeRaces.CompletesAtTheDeadline(null), Duration.ofMillis(50))
                        .body())
                .isEqualTo("done");
    }

    @Test
    void aFailureThatArrivesAtTheDeadlineIsReportedNotReplacedByATimeout() {
        IOException failure = new IOException("connection reset");
        assertThatThrownBy(() -> A2aService.awaitWithin(
                        new ExchangeRaces.CompletesAtTheDeadline(failure), Duration.ofMillis(50)))
                .isSameAs(failure);
    }

    @Test
    void anExchangeThatNeverCompletesIsCancelledAtTheDeadline() {
        CompletableFuture<HttpResponse<String>> never = new CompletableFuture<>();
        assertThatThrownBy(() -> A2aService.awaitWithin(never, Duration.ofMillis(50)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("50 ms");
        assertThat(never.isCancelled()).isTrue();
    }

    @Test
    void aRuntimeFailureOfTheExchangeReachesTheCallerAsAnIoExceptionLikeHttpClientSend() {
        RuntimeException failure = new IllegalStateException("body handler failed");
        CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(failure);

        assertThatThrownBy(() -> A2aService.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasCause(failure);
    }
}
