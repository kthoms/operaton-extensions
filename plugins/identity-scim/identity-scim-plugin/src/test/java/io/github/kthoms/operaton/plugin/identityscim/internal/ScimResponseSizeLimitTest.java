/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.identityscim.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.plugin.identityscim.ScimIdentityProviderPlugin;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.operaton.bpm.engine.impl.identity.IdentityProviderException;

/** A SCIM answer is read size-bounded by {@code maxResponseBytes}: the cap is accepted, one byte more fails. */
@Timeout(60)
class ScimResponseSizeLimitTest {

    private static final int CAP = 2048;

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);
    private final java.util.List<Throwable> errors = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/Users", exchange -> {
            // /Users/<status>/<bytes>: a JSON object of exactly that many bytes
            String[] parts = exchange.getRequestURI().getPath().split("/");
            int status = Integer.parseInt(parts[2]);
            byte[] body = json(Integer.parseInt(parts[3]));
            exchange.sendResponseHeaders(status, body.length);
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
        server.createContext("/announced", exchange -> {
            // announces far more than the cap and sends a few bytes only: the client must not wait for the rest
            exchange.sendResponseHeaders(200, 1_000_000L);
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

    private static byte[] json(int size) {
        String head = "{\"pad\":\"";
        String json = head + "x".repeat(size - head.length() - 2) + "\"}";
        assertThat(json.getBytes(StandardCharsets.UTF_8)).hasSize(size);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private ScimHttpClient client(String path) {
        ScimIdentityProviderPlugin plugin = new ScimIdentityProviderPlugin();
        plugin.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + path);
        plugin.setAuthenticationType("none");
        plugin.setMaxResponseBytes(CAP);
        return ScimHttpClient.create(plugin.validate(), System::nanoTime);
    }

    @Test
    void anAnswerOfExactlyTheCapIsAccepted() {
        assertThat(client("/Users/200/" + CAP).resource("", "1").path("pad").asText())
                .hasSize(CAP - 10);
    }

    @Test
    void anAnswerOneByteOverTheCapFailsNamingTheCapAndTheProperty() {
        assertThatThrownBy(() -> client("/Users/200/" + (CAP + 1)).resource("", "1"))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("announced: " + (CAP + 1) + " bytes")
                .hasMessageContaining("max-response-bytes");
    }

    @Test
    void anAnswerWithoutContentLengthOverTheCapFails() {
        assertThatThrownBy(() -> client("/chunked/200").resource("", "1"))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes");
    }

    @Test
    void anErrorAnswerOverTheCapFailsByItsStatusWithoutQuotingTheBody() {
        for (int status : new int[] {404, 500}) {
            assertThatThrownBy(
                            () -> client("/Users/" + status + "/" + (CAP + 1)).resource("", "1"))
                    .isInstanceOf(ScimHttpException.class)
                    .hasMessageContaining("failed with status " + status)
                    .hasMessageContaining("exceeded the " + CAP + " byte cap")
                    .satisfies(e -> {
                        assertThat(((ScimHttpException) e).getStatus()).isEqualTo(status);
                        assertThat(e.getMessage()).doesNotContain("xxxx");
                    });
        }
        assertThatThrownBy(() -> client("/chunked/503").resource("", "1"))
                .isInstanceOf(ScimHttpException.class)
                .hasMessageContaining("failed with status 503");
    }

    @Test
    void anAnnouncedLengthOverTheCapFailsWithoutTheBodyBeingNeeded() {
        assertThatThrownBy(() -> client("/announced").resource("", "1"))
                .isInstanceOf(IdentityProviderException.class)
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("announced: 1000000 bytes");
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
                                java.util.Map.of("Content-Length", java.util.List.of("not-a-number")), (k, v) -> true);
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
}
