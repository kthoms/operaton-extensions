/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** A local HTTP server for the unit tests: records every request and answers with what the test programs. No engine. */
final class StubServer implements AutoCloseable {

    record Request(String method, String path, String rawQuery, Map<String, List<String>> headers, byte[] body) {
        String header(String name) {
            return headers.entrySet().stream()
                    .filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().get(0))
                    .findFirst()
                    .orElse(null);
        }

        String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    /**
     * @param delayMillis wait before the headers
     * @param declaredLength the Content-Length announced, or -2 for the length of the body (a larger one truncates the answer)
     * @param bodyDelayMillis wait between the headers and the body
     */
    record Response(
            int status,
            Map<String, String> headers,
            byte[] body,
            long delayMillis,
            long declaredLength,
            long bodyDelayMillis) {
        Response(int status, Map<String, String> headers, byte[] body, long delayMillis) {
            this(status, headers, body, delayMillis, -2, 0);
        }

        Response withLocation(String location) {
            Map<String, String> h = new java.util.HashMap<>(headers);
            h.put("Location", location);
            return new Response(status, h, body, delayMillis, declaredLength, bodyDelayMillis);
        }

        /** Sends the headers at once and the body after {@code bodyDelayMillis}. */
        static Response stalling(int status, byte[] body, long bodyDelayMillis) {
            return new Response(status, Map.of("Content-Type", "application/json"), body, 0, -2, bodyDelayMillis);
        }

        static Response json(int status, String body) {
            return new Response(
                    status, Map.of("Content-Type", "application/json"), body.getBytes(StandardCharsets.UTF_8), 0);
        }

        static Response of(int status, String contentType, byte[] body) {
            return new Response(status, Map.of("Content-Type", contentType), body, 0);
        }

        static Response noContent() {
            return new Response(204, Map.of(), new byte[0], 0);
        }
    }

    private final HttpServer server;
    final List<Request> requests = new CopyOnWriteArrayList<>();
    final List<String> writeFailures = new CopyOnWriteArrayList<>();
    volatile Function<Request, Response> handler = request -> Response.json(200, "{}");

    StubServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the stub server", e);
        }
        server.createContext("/", exchange -> {
            try (exchange) {
                Request request = new Request(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().getRawPath(),
                        exchange.getRequestURI().getRawQuery(),
                        Map.copyOf(exchange.getRequestHeaders()),
                        exchange.getRequestBody().readAllBytes());
                requests.add(request);
                Response response = handler.apply(request);
                if (response.delayMillis() > 0) {
                    try {
                        Thread.sleep(response.delayMillis());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                response.headers()
                        .forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
                long length = response.declaredLength() != -2
                        ? response.declaredLength()
                        : response.body().length == 0 ? -1 : response.body().length;
                exchange.sendResponseHeaders(response.status(), length);
                if (response.body().length > 0 || length > 0) {
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.flush();
                        if (response.bodyDelayMillis() > 0) {
                            try {
                                Thread.sleep(response.bodyDelayMillis());
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                        }
                        out.write(response.body());
                    } catch (IOException e) {
                        // the client went away (a timeout test) or the announced length was not reached (a truncation
                        // test)
                        writeFailures.add(e.toString());
                    }
                }
            }
        });
        server.start();
    }

    StubServer answering(Function<Request, Response> handler) {
        this.handler = handler;
        return this;
    }

    StubServer answering(Response response) {
        return answering(request -> response);
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/engine-rest";
    }

    ApiClient apiClient() {
        return OperatonClientConfig.builder().baseUrl(baseUrl()).build().apiClient();
    }

    /** A client that is never used to send: for the tests of what the mapper and the settings do. */
    static ApiClient offlineClient() {
        return OperatonClientConfig.builder()
                .baseUrl("http://127.0.0.1:1/engine-rest")
                .build()
                .apiClient();
    }

    Request last() {
        return requests.get(requests.size() - 1);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
