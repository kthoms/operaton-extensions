/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A local server that answers every Invoke with {@code {}} and records the request headers; its
 * endpoint is published as the system property {@code lambda.test.stubEndpoint} for the {@code stub}
 * connection of {@code operaton.cfg.xml}.
 */
final class RecordingLambdaStub {

    static final List<Map<String, String>> REQUESTS = new CopyOnWriteArrayList<>();

    static {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                Map<String, String> headers = new java.util.HashMap<>();
                exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
                exchange.getRequestBody().readAllBytes();
                REQUESTS.add(headers);
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> {
                Thread thread = new Thread(r, "recording-lambda-stub");
                thread.setDaemon(true);
                return thread;
            }));
            server.start();
            System.setProperty(
                    "lambda.test.stubEndpoint",
                    "http://127.0.0.1:" + server.getAddress().getPort());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot start the recording Lambda stub", e);
        }
    }

    private RecordingLambdaStub() {}

    static void ensureStarted() {
        // the static initializer did the work
    }
}
