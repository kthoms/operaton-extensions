/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.identityscim.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.operaton.bpm.engine.impl.identity.IdentityProviderException;

/** An answer of the token endpoint is read size-bounded: the cap is accepted, one byte more fails the call. */
@Timeout(60)
class TokenEndpointSizeLimitTest {

    private static final int CAP = TokenEndpoint.MAX_BODY_BYTES;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);
    private final java.util.List<Throwable> errors = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/size", exchange -> {
            int size = Integer.parseInt(exchange.getRequestURI().getPath().substring("/size/".length()));
            byte[] body = json(size);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/status", exchange -> {
            // /status/<status>/<bytes>: an answer of that many bytes under that status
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
                    Integer.parseInt(exchange.getRequestURI().getPath().substring(9)), 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/announced", exchange -> {
            // announces far more than the cap and sends a few bytes only: the client must not wait for the rest
            exchange.sendResponseHeaders(200, 10L * CAP);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"pad\":\"".getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                errors.add(e);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
        assertThat(errors).as("failures inside the stub server").isEmpty();
    }

    /** A JSON object of exactly {@code size} bytes. */
    private static byte[] json(int size) {
        String head = "{\"access_token\":\"";
        String tail = "\"}";
        String json = head + "x".repeat(size - head.length() - tail.length()) + tail;
        assertThat(json.getBytes(StandardCharsets.UTF_8)).hasSize(size);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private TokenEndpoint.Response post(String path) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + path;
        return TokenEndpoint.post(HttpClient.newHttpClient(), url, Map.of("a", "b"), TIMEOUT);
    }

    @Test
    void anAnswerOfExactlyTheCapIsAccepted() {
        TokenEndpoint.Response response = post("/size/" + CAP);

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text("access_token")).hasSize(CAP - "{\"access_token\":\"\"}".length());
    }

    @Test
    void anAnswerOneByteOverTheCapFailsNamingTheCap() {
        assertThatThrownBy(() -> post("/size/" + (CAP + 1)))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessageContaining("/size/" + (CAP + 1))
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("announced: " + (CAP + 1) + " bytes");
    }

    @Test
    void anAnswerWithoutContentLengthOverTheCapFails() {
        assertThatThrownBy(() -> post("/chunked/200"))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes");
    }

    @Test
    void anErrorAnswerOverTheCapIsClassifiedByItsStatusAlone() {
        for (int status : new int[] {400, 401, 500}) {
            TokenEndpoint.Response response = post("/status/" + status + "/" + (CAP + 1));

            assertThat(response.status()).isEqualTo(status);
            assertThat(response.oversized()).isTrue();
            assertThat(response.body()).isNull();
            assertThat(ScimOAuthTokens.describe(response)).contains("exceeded the " + CAP + " byte cap");
        }
        assertThat(post("/chunked/503").status()).isEqualTo(503);
    }

    @Test
    void aMalformedContentLengthIsNotAnnouncedInsteadOfFailingWithANumberFormatException() throws Exception {
        java.net.http.HttpResponse.BodySubscriber<byte[]> subscriber = CappedBody.handler(CAP)
                .apply(new java.net.http.HttpResponse.ResponseInfo() {
                    @Override
                    public int statusCode() {
                        return 200;
                    }

                    @Override
                    public java.net.http.HttpHeaders headers() {
                        return java.net.http.HttpHeaders.of(
                                Map.of("Content-Length", java.util.List.of("not-a-number")), (k, v) -> true);
                    }

                    @Override
                    public java.net.http.HttpClient.Version version() {
                        return java.net.http.HttpClient.Version.HTTP_1_1;
                    }
                });
        subscriber.onSubscribe(new java.util.concurrent.Flow.Subscription() {
            @Override
            public void request(long n) {}

            @Override
            public void cancel() {}
        });
        subscriber.onNext(java.util.List.of(java.nio.ByteBuffer.wrap(new byte[CAP + 10])));

        assertThat(subscriber.getBody().toCompletableFuture().get()).hasSize(CAP + 1);
    }

    @Test
    void theCapOfTheReaderItselfIsBounded() {
        assertThatThrownBy(() -> CappedBody.handler(Integer.MAX_VALUE - 8))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2147483638");
        assertThat(CappedBody.handler(Integer.MAX_VALUE - 9)).isNotNull();
    }

    @Test
    void anAnnouncedLengthOverTheCapFailsWithoutTheBodyBeingNeeded() {
        assertThatThrownBy(() -> post("/announced"))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("announced: " + 10L * CAP + " bytes");
    }
}
