/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.OpenSearchClient;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.RestException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The request timeout bounds the whole exchange: a server that sends the headers and stalls the body cannot hold the caller. */
@Timeout(60)
class OpenSearchClientBodyTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMillis(500);

    private static OpenSearchClient client(String base) {
        OpenSearchConnection connection = new OpenSearchConnection(
                List.of(URI.create(base)),
                null,
                null,
                null,
                TlsSettings.defaults(),
                Duration.ofSeconds(5),
                TIMEOUT,
                OpenSearchConnection.DEFAULT_MAX_RESPONSE_BYTES);
        return new OpenSearchClient(connection, new ObjectMapper());
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 503})
    void aBodyThatStallsAfterTheHeadersFailsWithinTheTimeout(int status) {
        try (StalledBodyServer server = new StalledBodyServer("{\"ok\":true}")) {
            OpenSearchClient client = client(server.url("/stall/" + status));
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.execute("GET", "/_search", null, "application/json"))
                    .isInstanceOf(RestException.class)
                    .hasMessageContaining("HttpTimeoutException")
                    .hasMessageContaining("500 ms")
                    .satisfies(
                            e -> assertThat(((RestException) e).isRetryable()).isTrue());

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.plusSeconds(5));
        }
    }

    @Test
    void aNormalAnswerStillWorks() {
        try (StalledBodyServer server = new StalledBodyServer("{\"ok\":true}")) {
            assertThat(client(server.url(""))
                            .execute("GET", "/ok", null, "application/json")
                            .path("ok")
                            .asBoolean())
                    .isTrue();
        }
    }
}
