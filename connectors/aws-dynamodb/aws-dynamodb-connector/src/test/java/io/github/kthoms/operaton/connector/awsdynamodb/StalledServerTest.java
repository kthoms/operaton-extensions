/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** CFG-10: a server that accepts the connection and never answers fails the call within the bound. */
class StalledServerTest {

    @Test
    void aStalledServerFailsTheCallWithinTheCallTimeout() throws IOException {
        List<Socket> accepted = new CopyOnWriteArrayList<>();
        try (ServerSocket server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress())) {
            Thread acceptor = new Thread(() -> {
                try {
                    while (true) {
                        accepted.add(server.accept());
                    }
                } catch (IOException closed) {
                    // the test closed the server socket
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
            config.setEndpoint("http://127.0.0.1:" + server.getLocalPort());
            config.setRegion("eu-west-1");
            config.setAccessKey("throwaway");
            config.setSecretKey("throwaway");
            config.setSocketTimeout(Duration.ofMillis(500));
            config.setCallTimeout(Duration.ofSeconds(2));
            try (DynamoDbConnectionRegistry registry = new DynamoDbConnectionRegistry(Map.of("t", config), "t")) {
                long start = System.nanoTime();

                assertThatThrownBy(() ->
                                registry.connection("t").get("shipments", Map.of("shipmentId", "x"), false, null, null))
                        .isInstanceOf(DynamoDbConnectorException.class)
                        .hasMessageContaining("Cannot get an item of table shipments");

                assertThat(Duration.ofNanos(System.nanoTime() - start))
                        .isGreaterThanOrEqualTo(Duration.ofMillis(400))
                        .isLessThan(Duration.ofSeconds(4));
            }
        } finally {
            for (Socket socket : accepted) {
                socket.close();
            }
        }
    }

    @Test
    void aMultiPageQueryOnASlowServerFailsWithinTheCallTimeoutNotTwiceIt() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger();
        byte[] page =
                "{\"Items\":[{\"shipmentId\":{\"S\":\"x\"}}],\"Count\":1,\"ScannedCount\":1,\"LastEvaluatedKey\":{\"shipmentId\":{\"S\":\"x\"}}}"
                        .getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            try {
                // a deliberate delay inside the test double: every page takes 700 ms
                never.await(700, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.getResponseHeaders().add("Content-Type", "application/x-amz-json-1.0");
            exchange.sendResponseHeaders(200, page.length);
            exchange.getResponseBody().write(page);
            exchange.close();
        });
        server.start();
        try {
            DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
            config.setEndpoint("http://127.0.0.1:" + server.getAddress().getPort());
            config.setRegion("eu-west-1");
            config.setAccessKey("throwaway");
            config.setSecretKey("throwaway");
            config.setSocketTimeout(Duration.ofSeconds(1));
            config.setCallTimeout(Duration.ofSeconds(2));
            try (DynamoDbConnectionRegistry registry = new DynamoDbConnectionRegistry(Map.of("t", config), "t")) {
                long start = System.nanoTime();

                assertThatThrownBy(() -> registry.connection("t")
                                .query(
                                        "shipments",
                                        null,
                                        "shipmentId = :id",
                                        null,
                                        null,
                                        null,
                                        Map.of(":id", "x"),
                                        true,
                                        false,
                                        null,
                                        100))
                        .isInstanceOf(DynamoDbConnectorException.class)
                        .hasMessageContaining("query");

                Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
                // pages 1 and 2 succeed (1.4 s), page 3 is cut at the remaining 0.6 s: about 2 s in all
                assertThat(requests.get()).isGreaterThanOrEqualTo(3);
                assertThat(elapsed)
                        .isGreaterThanOrEqualTo(Duration.ofMillis(1900))
                        .isLessThan(Duration.ofMillis(2600));
            }
        } finally {
            server.stop(0);
        }
    }
}
