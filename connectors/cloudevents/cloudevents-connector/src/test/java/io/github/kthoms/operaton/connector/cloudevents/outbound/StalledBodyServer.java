/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A local HTTP server for the "answer stalls after the headers" case. {@code /stall[/status[/...]]} sends the
 * status line, the headers (a body of a million bytes is announced) and one byte, then holds the connection
 * open until the server is closed. {@code /ok} answers with the body given to the constructor, and
 * {@code /big/<n>} with {@code n} bytes.
 */
final class StalledBodyServer implements AutoCloseable {

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final CountDownLatch release = new CountDownLatch(1);

    /** The headers (lower-cased names) of every request received, in order. */
    final List<Map<String, String>> requests = new CopyOnWriteArrayList<>();

    StalledBodyServer(String okBody) {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the test http server", e);
        }
        server.setExecutor(executor);
        server.createContext("/ok", exchange -> {
            byte[] body = okBody.getBytes(StandardCharsets.UTF_8);
            receive(exchange);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/big", exchange -> {
            String[] segments = exchange.getRequestURI().getPath().split("/");
            int size = Integer.parseInt(segments[2]);
            receive(exchange);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, size);
            try (OutputStream out = exchange.getResponseBody()) {
                byte[] chunk = new byte[8192];
                Arrays.fill(chunk, (byte) 'a');
                for (int left = size; left > 0; left -= chunk.length) {
                    out.write(chunk, 0, Math.min(chunk.length, left));
                }
            }
        });
        server.createContext("/stall", this::stall);
        server.start();
    }

    private void stall(HttpExchange exchange) throws IOException {
        String[] segments = exchange.getRequestURI().getPath().split("/");
        int status = segments.length > 2 && segments[2].matches("\\d{3}") ? Integer.parseInt(segments[2]) : 200;
        receive(exchange);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, 1_000_000);
        OutputStream out = exchange.getResponseBody();
        out.write('{');
        out.flush();
        try {
            release.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            exchange.close();
        } catch (RuntimeException closing) {
            // the client has long gone; closing a response that is shorter than announced may complain
        }
    }

    private void receive(HttpExchange exchange) throws IOException {
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders()
                .forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), values.get(0)));
        requests.add(headers);
        exchange.getRequestBody().readAllBytes();
    }

    /** The URL of {@code path} on this server. */
    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    @Override
    public void close() {
        release.countDown();
        server.stop(0);
        executor.shutdownNow();
    }
}
