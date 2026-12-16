/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The request timeout bounds the whole exchange: an API server that sends the headers and stalls the body cannot hold
 * the caller. The token endpoint is WireMock, the API a {@link StalledBodyServer}.
 */
@Timeout(60)
class GoogleHttpBodyTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static Map<String, Object> read() {
        return Fixture.params("operation", "sheets.read", "spreadsheetId", "SHEET1", "range", "Sheet1!A1:B2");
    }

    private static GoogleWorkspaceClient client(String apiBase) {
        Fixture.stubToken(wm);
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setSheetsBaseUrl(apiBase);
        config.setRequestTimeout(TIMEOUT);
        return Fixture.client(config, new Fixture.RecordingSleeper(), new Fixture.MovableClock());
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 500})
    void aBodyThatStallsAfterTheHeadersFailsWithinTheTimeout(int status) {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            GoogleWorkspaceClient client = client(server.url("/stall/" + status));
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.execute(read(), true))
                    .isInstanceOf(GoogleWorkspaceException.class)
                    .hasMessageContaining("Cannot call")
                    .hasMessageContaining("HttpTimeoutException");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    /** An announced size above the limit is refused before the body is read: no waiting for a stalled body. */
    @Test
    void anAnnouncedSizeAboveTheLimitIsRefusedWithoutReadingTheBody() {
        try (StalledBodyServer server = new StalledBodyServer("{}")) {
            Fixture.stubToken(wm);
            GoogleAccountConfig config = Fixture.account(wm.baseUrl());
            config.setRequestTimeout(TIMEOUT);
            GoogleHttp http = new GoogleHttp(
                    "main",
                    config,
                    ServiceAccountKey.parse(config.getServiceAccountKeyJson(), null),
                    new Fixture.RecordingSleeper(),
                    new Fixture.MovableClock());
            long start = System.nanoTime();

            // the server announces 1,000,000 bytes and stalls; the limit is 3
            assertThatThrownBy(() -> http.call("GET", URI.create(server.url("/stall")), Map.of(), null, null, true, 3))
                    .isInstanceOf(GoogleWorkspaceException.class)
                    .hasMessageContaining("answers with 1000000 bytes, more than the allowed 3");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT);
        }
    }

    @Test
    void aNormalAnswerStillWorks() {
        try (StalledBodyServer server = new StalledBodyServer(
                "{\"range\":\"Sheet1!A1:B2\",\"majorDimension\":\"ROWS\",\"values\":[[\"a\",\"b\"]]}")) {
            GoogleWorkspaceClient client = client(server.url("/ok"));

            assertThat(client.execute(read(), true)).isNotEmpty();
        }
    }

    @Test
    void anAnswerThatCompletesAtTheDeadlineIsReturnedNotDiscarded() throws Exception {
        assertThat(GoogleHttp.awaitWithin(new ExchangeRaces.CompletesAtTheDeadline(null), Duration.ofMillis(50))
                        .body())
                .isEqualTo("done");
    }

    @Test
    void aFailureThatArrivesAtTheDeadlineIsReportedNotReplacedByATimeout() {
        IOException failure = new IOException("connection reset");
        assertThatThrownBy(() -> GoogleHttp.awaitWithin(
                        new ExchangeRaces.CompletesAtTheDeadline(failure), Duration.ofMillis(50)))
                .isSameAs(failure);
    }

    @Test
    void anExchangeThatNeverCompletesIsCancelledAtTheDeadline() {
        CompletableFuture<HttpResponse<String>> never = new CompletableFuture<>();
        assertThatThrownBy(() -> GoogleHttp.awaitWithin(never, Duration.ofMillis(50)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("50 ms");
        assertThat(never.isCancelled()).isTrue();
    }

    @Test
    void aRuntimeFailureOfTheExchangeReachesTheCallerAsAnIoExceptionLikeHttpClientSend() {
        RuntimeException failure = new IllegalStateException("body handler failed");
        CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(failure);

        assertThatThrownBy(() -> GoogleHttp.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasCause(failure);
    }
}
