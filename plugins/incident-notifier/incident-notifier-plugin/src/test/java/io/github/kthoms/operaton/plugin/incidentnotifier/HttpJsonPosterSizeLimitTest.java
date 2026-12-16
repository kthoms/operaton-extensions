/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.incidentnotifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** A webhook answer is read size-bounded: the cap is accepted, one byte more fails the post (an error answer too). */
@Timeout(60)
class HttpJsonPosterSizeLimitTest {

    private static final int CAP = HttpJsonPoster.MAX_ANSWER_BYTES;

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);
    private final java.util.List<Throwable> errors = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final HttpJsonPoster poster = new HttpJsonPoster(Duration.ofSeconds(5));

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        // /size/<status>/<bytes>
        server.createContext("/size", exchange -> {
            String[] parts = exchange.getRequestURI().getPath().split("/");
            int status = Integer.parseInt(parts[2]);
            byte[] body = "x".repeat(Integer.parseInt(parts[3])).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/chunked", exchange -> {
            // no Content-Length: the answer is sent chunked and is larger than the cap
            byte[] body = "x".repeat(CAP + 4096).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(
                    Integer.parseInt(exchange.getRequestURI().getPath().substring(9, 12)), 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/announced", exchange -> {
            // announces far more than the cap and sends a few bytes only: the client must not wait for the rest
            exchange.sendResponseHeaders(
                    Integer.parseInt(exchange.getRequestURI().getPath().substring(11)), 10L * CAP);
            OutputStream out = exchange.getResponseBody();
            out.write("xxxx".getBytes(StandardCharsets.UTF_8));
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

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    @Test
    void anAnswerOfExactlyTheCapIsAccepted() {
        assertThatCode(() -> poster.post(uri("/size/200/" + CAP), Map.of(), "{}"))
                .doesNotThrowAnyException();
    }

    @Test
    void anErrorAnswerOfExactlyTheCapKeepsItsShortenedBodyInTheFailure() {
        assertThatThrownBy(() -> poster.post(uri("/size/500/" + CAP), Map.of(), "{}"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("returned HTTP 500: " + "x".repeat(200) + "...");
    }

    @Test
    void aSuccessAnswerOverTheCapStillIsADeliveredNotification() {
        assertThatCode(() -> poster.post(uri("/size/200/" + (CAP + 1)), Map.of(), "{}"))
                .doesNotThrowAnyException();
        assertThatCode(() -> poster.post(uri("/chunked/202"), Map.of(), "{}")).doesNotThrowAnyException();
        assertThatCode(() -> poster.post(uri("/announced/200"), Map.of(), "{}")).doesNotThrowAnyException();
    }

    @Test
    void anErrorAnswerWithoutContentLengthOverTheCapFailsNamingTheStatus() {
        assertThatThrownBy(() -> poster.post(uri("/chunked/500"), Map.of(), "{}"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("returned HTTP 500")
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("xxxx"));
    }

    @Test
    void anErrorAnswerOverTheCapStillProducesItsFailureReportWithoutTheBody() {
        assertThatThrownBy(() -> poster.post(uri("/size/503/" + (CAP + 1)), Map.of(), "{}"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining(
                        "POST to http://127.0.0.1:" + server.getAddress().getPort())
                .hasMessageContaining("returned HTTP 503")
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("announced: " + (CAP + 1) + " bytes")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("xxxx"));
    }

    @Test
    void anAnnouncedLengthOverTheCapFailsWithoutTheBodyBeingNeeded() {
        assertThatThrownBy(() -> poster.post(uri("/announced/500"), Map.of(), "{}"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("returned HTTP 500")
                .hasMessageContaining("is larger than the allowed " + CAP + " bytes")
                .hasMessageContaining("announced: " + 10L * CAP + " bytes");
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
}
