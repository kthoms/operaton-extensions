/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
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
class HttpTransportBodyTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    private static ChatClient client(String webhookUrl) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("generic-webhook");
        config.setWebhookUrl(webhookUrl);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(TIMEOUT);
        return new ChatClient("relay", config);
    }

    private static ChatMessage message() {
        return ChatMessage.builder().text("hello").build();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 500})
    void aBodyThatStallsAfterTheHeadersFailsWithinTheTimeout(int status) {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            ChatClient client = client(server.url("/stall/" + status));
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.send(message()))
                    .isInstanceOf(ChatException.class)
                    .hasMessageContaining("Cannot call chat channel 'relay'")
                    .hasMessageContaining("HttpTimeoutException");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    @Test
    void aNormalAnswerStillWorks() {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            assertThat(client(server.url("/ok")).send(message())).isNotNull();
        }
    }

    @Test
    void anAnswerThatCompletesAtTheDeadlineIsReturnedNotDiscarded() throws Exception {
        assertThat(HttpTransport.awaitWithin(new ExchangeRaces.CompletesAtTheDeadline(null), Duration.ofMillis(50))
                        .body())
                .isEqualTo("done");
    }

    @Test
    void aFailureThatArrivesAtTheDeadlineIsReportedNotReplacedByATimeout() {
        IOException failure = new IOException("connection reset");
        assertThatThrownBy(() -> HttpTransport.awaitWithin(
                        new ExchangeRaces.CompletesAtTheDeadline(failure), Duration.ofMillis(50)))
                .isSameAs(failure);
    }

    @Test
    void anExchangeThatNeverCompletesIsCancelledAtTheDeadline() {
        CompletableFuture<HttpResponse<String>> never = new CompletableFuture<>();
        assertThatThrownBy(() -> HttpTransport.awaitWithin(never, Duration.ofMillis(50)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("50 ms");
        assertThat(never.isCancelled()).isTrue();
    }

    @Test
    void aRuntimeFailureOfTheExchangeReachesTheCallerAsAnIoExceptionLikeHttpClientSend() {
        RuntimeException failure = new IllegalStateException("body handler failed");
        CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(failure);

        assertThatThrownBy(() -> HttpTransport.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasCause(failure);
    }
}
