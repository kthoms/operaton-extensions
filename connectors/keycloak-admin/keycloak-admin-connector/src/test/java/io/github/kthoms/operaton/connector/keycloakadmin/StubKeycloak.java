/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A scripted stand-in for Keycloak on a dynamic loopback port, for the transport behaviour a real Keycloak
 * cannot be made to show (Retry-After, a stalled or oversized body, a revoked token): the token endpoint issues
 * {@code token-1}, {@code token-2}, ... and every admin request takes the next scripted answer.
 */
final class StubKeycloak implements AutoCloseable {

    /** One scripted answer to an admin request. */
    @FunctionalInterface
    interface Answer {
        void answer(HttpExchange exchange) throws IOException;
    }

    private final HttpServer server;
    private final Deque<Answer> answers = new ArrayDeque<>();
    private final AtomicInteger tokens = new AtomicInteger();
    final List<String> requests = new CopyOnWriteArrayList<>();
    final List<String> authorizations = new CopyOnWriteArrayList<>();
    /** The path of every token request, for example {@code /realms/master/protocol/openid-connect/token}. */
    final List<String> tokenPaths = new CopyOnWriteArrayList<>();

    volatile int tokenStatus = 200;
    volatile long expiresIn = 300;
    /** When set, the token endpoint answers this body with 200 instead of a valid token. */
    volatile String tokenBody;
    /** How long the token endpoint holds a request before it answers. */
    volatile long tokenDelayMillis;

    StubKeycloak() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/realms/", this::token);
        server.createContext("/admin/realms/", this::admin);
        server.start();
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    int tokensIssued() {
        return tokens.get();
    }

    synchronized StubKeycloak then(Answer answer) {
        answers.add(answer);
        return this;
    }

    StubKeycloak then(int status, String json, String... headers) {
        return then(exchange -> respond(exchange, status, json, headers));
    }

    private void token(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        tokenPaths.add(exchange.getRequestURI().getRawPath());
        if (tokenDelayMillis > 0) {
            try {
                Thread.sleep(tokenDelayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
        }
        if (tokenBody != null) {
            respond(exchange, 200, tokenBody);
            return;
        }
        if (tokenStatus != 200) {
            respond(
                    exchange,
                    tokenStatus,
                    "{\"error\":\"unauthorized_client\",\"error_description\":\"Invalid client"
                            + " or Invalid client credentials\"}");
            return;
        }
        respond(
                exchange,
                200,
                "{\"access_token\":\"token-" + tokens.incrementAndGet() + "\",\"token_type\":\"Bearer\","
                        + "\"expires_in\":" + expiresIn + "}");
    }

    private void admin(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
        authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
        Answer next;
        synchronized (this) {
            next = answers.poll();
        }
        if (next == null) {
            respond(exchange, 500, "{\"error\":\"no scripted answer\"}");
            return;
        }
        next.answer(exchange);
    }

    static void respond(HttpExchange exchange, int status, String json, String... headers) throws IOException {
        for (int i = 0; i < headers.length; i += 2) {
            exchange.getResponseHeaders().add(headers[i], headers[i + 1]);
        }
        byte[] body = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
