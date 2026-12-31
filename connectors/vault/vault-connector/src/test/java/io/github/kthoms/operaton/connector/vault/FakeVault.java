/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

/**
 * A protocol-level stand-in for answers a real Vault does not give on demand: stalled or oversized
 * bodies, deep nesting, unreadable confirmations, proxy errors, redirects, AppRole leases. Each path
 * gets a fixed answer; the requests are recorded. Runs on a loopback port of the JDK's HTTP server.
 */
final class FakeVault implements AutoCloseable {

    /** A recorded request: method, path with query, the headers of interest and the body. */
    record Request(String method, String path, Map<String, String> headers, String body) {}

    /** What to send for one path. */
    interface Answer {
        void send(HttpExchange exchange) throws IOException;
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);

    FakeVault() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the fake Vault", e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
    }

    String address() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    VaultConnectionProperties connection() {
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress(address());
        config.setToken("fake-token");
        return config;
    }

    /** Answers {@code path} (with query) with {@code status} and the JSON {@code body}. */
    FakeVault on(String path, int status, String body) {
        answers.put(path, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        });
        return this;
    }

    /** Answers {@code path} with a custom answer. */
    FakeVault on(String path, Answer answer) {
        answers.put(path, answer);
        return this;
    }

    /** Sends the headers and part of the body, then stalls until {@link #close()}. */
    static Answer stalledBody() {
        return exchange -> {
            exchange.sendResponseHeaders(200, 100);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"data\":".getBytes(StandardCharsets.UTF_8));
            out.flush();
            FakeVault owner = (FakeVault) exchange.getAttribute("owner");
            try {
                owner.release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    /** A chunked answer (no Content-Length) of {@code bytes} bytes of a JSON string. */
    static Answer chunked(int bytes) {
        return exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("{\"data\":{\"x\":\"".getBytes(StandardCharsets.UTF_8));
                byte[] block = "a".repeat(8192).getBytes(StandardCharsets.UTF_8);
                for (int written = 0; written < bytes; written += block.length) {
                    out.write(block);
                }
                out.write("\"}}".getBytes(StandardCharsets.UTF_8));
            }
        };
    }

    private void handle(HttpExchange exchange) throws IOException {
        exchange.setAttribute("owner", this);
        String path = exchange.getRequestURI().getRawPath()
                + (exchange.getRequestURI().getRawQuery() == null
                        ? ""
                        : "?" + exchange.getRequestURI().getRawQuery());
        Map<String, String> headers = new ConcurrentHashMap<>();
        for (String name : List.of("X-Vault-Token", "X-Vault-Namespace", "X-Vault-Request", "Content-Type")) {
            String value = exchange.getRequestHeaders().getFirst(name);
            if (value != null) {
                headers.put(name, value);
            }
        }
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Request(exchange.getRequestMethod(), path, headers, body));
        Answer answer = answers.get(path);
        if (answer == null) {
            byte[] bytes = "{\"errors\":[\"no answer configured\"]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(599, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
            return;
        }
        answer.send(exchange);
    }

    @Override
    public void close() {
        release.countDown();
        server.stop(0);
    }
}
