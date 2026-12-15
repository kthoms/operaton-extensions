/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventRoute;
import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventsHandler;
import io.github.kthoms.operaton.connector.cloudevents.inbound.TokenVerifier;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** A client that never sends its body is disconnected, over real sockets, in front of an embedded engine. */
@Deployment(resources = {"bpmn/starters.bpmn"})
class CloudEventsHttpServerRequestTimeoutTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private static CloudEventsHandler handler() {
        return CloudEventsHandler.builder(
                        engine.getProcessEngine().getRuntimeService(),
                        engine.getProcessEngine().getRepositoryService())
                .route(CloudEventRoute.builder("placed")
                        .type("com.acme.order.placed")
                        .processDefinitionKey("starter")
                        .build())
                .idempotencyStore(new InMemoryIdempotencyStore())
                .verifier(TokenVerifier.builder().token("timeout-token").build())
                .build();
    }

    @Test
    void serverDisconnectsAClientThatDoesNotSendItsBody() throws Exception {
        try (CloudEventsHttpServer server = CloudEventsHttpServer.builder(handler())
                .port(0)
                .threads(1)
                .requestTimeout(Duration.ofMillis(300))
                .build()) {
            server.start();
            try (Socket slow = new Socket("127.0.0.1", server.port())) {
                slow.setSoTimeout(10_000);
                OutputStream out = slow.getOutputStream();
                out.write(("POST /operaton-cloudevents HTTP/1.1\r\nHost: localhost\r\n"
                                + "Content-Type: application/cloudevents+json\r\nContent-Length: 100\r\n\r\n{\"spec")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                InputStream in = slow.getInputStream();
                long started = System.nanoTime();
                int read;
                try {
                    read = in.read();
                } catch (SocketTimeoutException e) {
                    throw new AssertionError("the server kept the connection of a client that stalled its body", e);
                } catch (IOException reset) {
                    read = -1; // a reset is a closed connection as well
                }
                assertThat(read).as("connection closed without an answer").isEqualTo(-1);
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
            }
            // the only worker thread is free again for the next delivery
            HttpResponse<String> next = HttpClient.newHttpClient()
                    .send(
                            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/elsewhere"))
                                    .timeout(Duration.ofSeconds(5))
                                    .POST(HttpRequest.BodyPublishers.ofString("x"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertThat(next.statusCode()).isEqualTo(404);
            assertThat(engine.getProcessEngine()
                            .getRuntimeService()
                            .createProcessInstanceQuery()
                            .count())
                    .as("a delivery whose body never arrived starts nothing")
                    .isZero();
        }
    }

    @Test
    void requestTimeoutMustBePositive() {
        assertThatThrownBy(() -> CloudEventsHttpServer.builder(handler()).requestTimeout(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
