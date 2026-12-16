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
 * A local server that answers every Invoke with {@link #body} ({@code {}} unless a test sets another) and records the request headers; its
 * endpoint is published as the system property {@code lambda.test.stubEndpoint} for the {@code stub}
 * connection of {@code operaton.cfg.xml}.
 */
final class RecordingLambdaStub {

    static final List<Map<String, String>> REQUESTS = new CopyOnWriteArrayList<>();

    /** The response body of every Invoke; a test that changes it resets it to {@code {}} afterwards. */
    static volatile String body = "{}";

    /** The body of an Event answer (202); empty unless a test sets another and resets it afterwards. */
    static volatile String eventBody = "";

    /** The {@code X-Amz-Executed-Version} header of an Event answer; none unless a test sets it and resets it. */
    static volatile String eventExecutedVersion = null;

    static {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                Map<String, String> headers = new java.util.HashMap<>();
                exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
                exchange.getRequestBody().readAllBytes();
                REQUESTS.add(headers);
                // an Event invocation is accepted with 202 and, normally, no body
                boolean event = "Event".equals(headers.get("x-amz-invocation-type"));
                byte[] answer = (event ? eventBody : body).getBytes(StandardCharsets.UTF_8);
                if (event && eventExecutedVersion != null) {
                    exchange.getResponseHeaders().add("X-Amz-Executed-Version", eventExecutedVersion);
                }
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(event ? 202 : 200, answer.length == 0 ? -1 : answer.length);
                if (answer.length > 0) {
                    exchange.getResponseBody().write(answer);
                }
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
