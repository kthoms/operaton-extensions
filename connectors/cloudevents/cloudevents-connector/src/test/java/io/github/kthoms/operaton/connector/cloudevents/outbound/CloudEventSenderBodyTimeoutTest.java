/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.cloudevents.CloudEvent;
import io.cloudevents.core.builder.CloudEventBuilder;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The request timeout bounds the whole exchange: a receiver that sends the headers and stalls the body cannot hold the caller. */
@Timeout(60)
class CloudEventSenderBodyTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    private static final CloudEvent EVENT = CloudEventBuilder.v1()
            .withId("b-1")
            .withType("com.acme.body")
            .withSource(URI.create("/s"))
            .build();

    private static CloudEventSender sender(String url) {
        return new CloudEventSender(CloudEventTarget.builder("stalled")
                .url(url)
                .requestTimeout(TIMEOUT)
                .maxAttempts(1)
                .build());
    }

    @ParameterizedTest
    @ValueSource(ints = {202, 503})
    void aBodyThatStallsAfterTheHeadersFailsWithinTheTimeout(int status) {
        try (StalledBodyServer server = new StalledBodyServer("");
                CloudEventSender sender = sender(server.url("/stall/" + status))) {
            long start = System.nanoTime();

            assertThatThrownBy(() -> sender.send(EVENT, EncodingMode.BINARY))
                    .isInstanceOfSatisfying(CloudEventDeliveryException.class, e -> {
                        assertThat(e.attempts()).isEqualTo(1);
                        assertThat(e.status()).isZero();
                        assertThat(e.getCause())
                                .isInstanceOf(HttpTimeoutException.class)
                                .hasMessageContaining("500 ms");
                    });

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    /**
     * A receiver that accepted the event but whose answer then stalls is indistinguishable from one that never got
     * it, so the event is sent again: every attempt must carry the same id (and source), the key receivers
     * de-duplicate on.
     */
    @Test
    void aRetryAfterAStalledAcceptedAnswerCarriesTheSameEventId() {
        try (StalledBodyServer server = new StalledBodyServer("");
                CloudEventSender sender = new CloudEventSender(CloudEventTarget.builder("stalled")
                        .url(server.url("/stall/202"))
                        .requestTimeout(TIMEOUT)
                        .maxAttempts(3)
                        .initialBackoff(Duration.ofMillis(10))
                        .build())) {
            assertThatThrownBy(() -> sender.send(EVENT, EncodingMode.BINARY))
                    .isInstanceOfSatisfying(
                            CloudEventDeliveryException.class,
                            e -> assertThat(e.attempts()).isEqualTo(3));

            assertThat(server.requests).hasSize(3);
            assertThat(server.requests).extracting(h -> h.get("ce-id")).containsOnly("b-1");
            assertThat(server.requests).extracting(h -> h.get("ce-source")).containsOnly("/s");
        }
    }

    @Test
    void aNormalAnswerStillWorks() {
        try (StalledBodyServer server = new StalledBodyServer("");
                CloudEventSender sender = sender(server.url("/ok"))) {
            assertThat(sender.send(EVENT, EncodingMode.BINARY)).isEqualTo(200);
        }
    }

    @Test
    void anAnswerThatCompletesAtTheDeadlineIsReturnedNotDiscarded() throws Exception {
        assertThat(CloudEventSender.awaitWithin(new ExchangeRaces.CompletesAtTheDeadline(null), Duration.ofMillis(50))
                        .body())
                .isEqualTo("done");
    }

    @Test
    void aFailureThatArrivesAtTheDeadlineIsReportedNotReplacedByATimeout() {
        IOException failure = new IOException("connection reset");
        assertThatThrownBy(() -> CloudEventSender.awaitWithin(
                        new ExchangeRaces.CompletesAtTheDeadline(failure), Duration.ofMillis(50)))
                .isSameAs(failure);
    }

    @Test
    void anExchangeThatNeverCompletesIsCancelledAtTheDeadline() {
        CompletableFuture<HttpResponse<String>> never = new CompletableFuture<>();
        assertThatThrownBy(() -> CloudEventSender.awaitWithin(never, Duration.ofMillis(50)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("50 ms");
        assertThat(never.isCancelled()).isTrue();
    }

    @Test
    void aRuntimeFailureOfTheExchangeReachesTheCallerAsAnIoExceptionLikeHttpClientSend() {
        RuntimeException failure = new IllegalStateException("body handler failed");
        CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(failure);

        assertThatThrownBy(() -> CloudEventSender.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasCause(failure);
    }
}
