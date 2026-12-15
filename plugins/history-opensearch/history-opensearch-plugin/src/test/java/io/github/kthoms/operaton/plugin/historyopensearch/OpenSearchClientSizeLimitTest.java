/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.OpenSearchClient;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.RestException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** An answer is read size-bounded by {@code maxResponseBytes}: the cap is accepted, one byte more fails the call. */
@Timeout(60)
class OpenSearchClientSizeLimitTest {

    private static final int CAP = 2048;

    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        // /size/<status>/<bytes>: a JSON object of exactly that many bytes
        server.createContext("/size", exchange -> {
            String[] parts = exchange.getRequestURI().getPath().split("/");
            byte[] body = json(Integer.parseInt(parts[3]));
            exchange.sendResponseHeaders(Integer.parseInt(parts[2]), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/chunked", exchange -> {
            // no Content-Length: the answer is sent chunked and is larger than the cap
            byte[] body = json(CAP + 4096);
            exchange.sendResponseHeaders(
                    Integer.parseInt(exchange.getRequestURI().getPath().substring(9, 12)), 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static byte[] json(int size) {
        String head = "{\"pad\":\"";
        String json = head + "x".repeat(size - head.length() - 2) + "\"}";
        assertThat(json.getBytes(StandardCharsets.UTF_8)).hasSize(size);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static OpenSearchClient client(String base) {
        OpenSearchConnection connection = new OpenSearchConnection(
                List.of(URI.create(base)),
                null,
                null,
                null,
                TlsSettings.defaults(),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                CAP);
        return new OpenSearchClient(connection, new ObjectMapper());
    }

    private OpenSearchClient client() {
        return client("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @Test
    void anAnswerOfExactlyTheCapIsAccepted() {
        assertThat(client().execute("POST", "/size/200/" + CAP, "{}", "application/json")
                        .path("pad")
                        .asText())
                .hasSize(CAP - 10);
    }

    @Test
    void anAnswerOneByteOverTheCapFailsNamingTheCapTheSizeAndTheProperty() {
        assertThatThrownBy(() -> client().execute("POST", "/size/200/" + (CAP + 1), "{}", "application/json"))
                .isInstanceOf(RestException.class)
                .hasMessageContaining(
                        "POST http://127.0.0.1:" + server.getAddress().getPort() + "/size/200/")
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("announced: " + (CAP + 1) + " bytes")
                .hasMessageContaining("max-response-bytes")
                .satisfies(e -> assertThat(((RestException) e).isRetryable()).isFalse());
    }

    @Test
    void anAnswerWithoutContentLengthOverTheCapFails() {
        assertThatThrownBy(() -> client().execute("POST", "/chunked/200", "{}", "application/json"))
                .isInstanceOf(RestException.class)
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .satisfies(e -> assertThat(((RestException) e).isRetryable()).isFalse());
    }

    @Test
    void anErrorAnswerOverTheCapKeepsTheRetryabilityOfItsStatus() {
        assertThatThrownBy(() -> client().execute("POST", "/size/503/" + (CAP + 1), "{}", "application/json"))
                .isInstanceOf(RestException.class)
                .hasMessageContaining("HTTP 503")
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .satisfies(e -> {
                    assertThat(((RestException) e).isRetryable()).isTrue();
                    assertThat(((RestException) e).getStatus()).isEqualTo(503);
                });
        assertThatThrownBy(() -> client().execute("POST", "/size/400/" + (CAP + 1), "{}", "application/json"))
                .isInstanceOf(RestException.class)
                .hasMessageContaining("HTTP 400")
                .satisfies(e -> assertThat(((RestException) e).isRetryable()).isFalse());
        assertThatThrownBy(() -> client().execute("POST", "/chunked/500", "{}", "application/json"))
                .isInstanceOf(RestException.class)
                .hasMessageContaining("HTTP 500")
                .satisfies(e -> assertThat(((RestException) e).isRetryable()).isTrue());
    }

    @Test
    void anAnnouncedLengthOverTheCapFailsWithoutTheBodyBeingNeeded() {
        try (StalledBodyServer stalled = new StalledBodyServer("{}")) {
            // /stall announces a body of 1,000,000 bytes, sends one byte and then holds the connection
            assertThatThrownBy(() -> client(stalled.url("")).execute("GET", "/stall/200", null, "application/json"))
                    .isInstanceOf(RestException.class)
                    .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                    .hasMessageContaining("announced: 1000000 bytes");
        }
    }
}
