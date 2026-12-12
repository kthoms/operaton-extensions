/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.server;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.webhook.WebhookHandler;
import io.github.kthoms.operaton.connector.webhook.WebhookRequest;
import io.github.kthoms.operaton.connector.webhook.WebhookResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A small HTTP server for engines that run without a web container: it exposes a {@link WebhookHandler} at
 * {@code <basePath>/<routeId>} using the JDK's built-in {@code com.sun.net.httpserver}. Plain HTTP only and no
 * request-header limits beyond the JDK's own system properties ({@code sun.net.httpserver.*}): put a reverse proxy in
 * front of it for TLS and for exposure to the internet. By default it binds to the loopback address only. A request
 * body is read for at most {@code requestTimeout} (default 10 s); a slower client is disconnected, so it cannot hold a
 * worker thread. The time the JDK server spends on the request line and headers is not bounded by this class (the JDK
 * system property {@code sun.net.httpserver.maxReqTime} or the reverse proxy bounds it). Thread-safe; {@link #close()}
 * stops it.
 */
public final class WebhookHttpServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(WebhookHttpServer.class);

    private final WebhookHandler handler;
    private final HttpServer server;
    private final ExecutorService executor;
    private final ScheduledExecutorService watchdog;
    private final String basePath;
    private final Duration requestTimeout;

    private WebhookHttpServer(Builder b) throws IOException {
        this.handler = b.handler;
        this.basePath = b.basePath;
        this.requestTimeout = b.requestTimeout;
        this.server = HttpServer.create(new InetSocketAddress(b.host, b.port), 0);
        AtomicInteger counter = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(b.threads, runnable -> {
            Thread thread = new Thread(runnable, "operaton-webhook-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "operaton-webhook-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.createContext(basePath + "/", this::serve);
    }

    /** Starts building a server for a handler. */
    public static Builder builder(WebhookHandler handler) {
        return new Builder(handler);
    }

    /** Starts accepting deliveries. */
    public void start() {
        server.start();
        LOG.info("Webhook server listening on {}{}/<route>", server.getAddress(), basePath);
    }

    /** The port the server is bound to (useful with port 0). */
    public int port() {
        return server.getAddress().getPort();
    }

    /** Stops the server, waiting up to a few seconds for deliveries in progress. */
    @Override
    public void close() {
        server.stop(2);
        watchdog.shutdownNow();
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            WebhookResponse response;
            try {
                response = handle(exchange);
            } catch (IOException | RuntimeException e) {
                LOG.error("Webhook server could not read or answer a request", e);
                response = WebhookResponse.error(
                        500, "internal_error", null, "the server failed to process the request", null, Map.of());
            }
            if (response == null) {
                return; // the body did not arrive in time and the connection is closed: nobody to answer
            }
            write(exchange, response);
        }
    }

    private WebhookResponse handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String routeId = path.substring(basePath.length() + 1);
        if (routeId.isEmpty() || routeId.indexOf('/') >= 0) {
            return WebhookResponse.error(404, "unknown_route", null, "no webhook route at this path", null, Map.of());
        }
        WebhookRequest.Builder request = WebhookRequest.builder(routeId).method(exchange.getRequestMethod());
        Headers headers = exchange.getRequestHeaders();
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            header.getValue().forEach(value -> request.header(header.getKey(), value));
        }
        try {
            request.rawQuery(exchange.getRequestURI().getRawQuery());
        } catch (IllegalArgumentException e) {
            return WebhookResponse.error(
                    400, "malformed_query", routeId, "the query string is malformed", null, Map.of());
        }
        if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            byte[] body = readBody(exchange, routeId);
            if (body == null) {
                return null;
            }
            request.body(body);
        }
        return handler.handle(request.build());
    }

    /** The request body, or {@code null} when the client did not deliver it in time and was disconnected. */
    private byte[] readBody(HttpExchange exchange, String routeId) throws IOException {
        AtomicBoolean timedOut = new AtomicBoolean();
        ScheduledFuture<?> deadline = watchdog.schedule(
                () -> {
                    timedOut.set(true);
                    LOG.warn(
                            "Webhook delivery from {} did not send its body within {}; connection closed",
                            exchange.getRemoteAddress(),
                            requestTimeout);
                    // before the response headers are sent, closing the exchange closes the connection, which
                    // ends the blocked read below
                    exchange.close();
                },
                requestTimeout.toMillis(),
                TimeUnit.MILLISECONDS);
        byte[] body;
        try (InputStream in = exchange.getRequestBody()) {
            body = handler.readBody(routeId, in);
        } catch (IOException e) {
            if (timedOut.get()) {
                return null;
            }
            throw e;
        } finally {
            // a failed cancel means the watchdog already ran or is running right now: it closes the exchange, so
            // the response is lost and the delivery must not be processed, even if it has not set the flag yet
            if (!deadline.cancel(false)) {
                timedOut.set(true);
            }
        }
        return timedOut.get() ? null : body;
    }

    private static void write(HttpExchange exchange, WebhookResponse response) throws IOException {
        byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        response.headers()
                .forEach((name, value) -> exchange.getResponseHeaders().set(name, value));
        exchange.sendResponseHeaders(response.status(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /**
     * Builder; not thread-safe. Defaults: 127.0.0.1, port 8088, base path {@code /operaton-webhooks}, 8 threads,
     * request timeout 10 s.
     */
    public static final class Builder {
        private final WebhookHandler handler;
        private String host = "127.0.0.1";
        private int port = 8088;
        private String basePath = "/operaton-webhooks";
        private int threads = 8;
        private Duration requestTimeout = Duration.ofSeconds(10);

        private Builder(WebhookHandler handler) {
            this.handler = Objects.requireNonNull(handler, "handler");
        }

        /** The address to bind to; {@code 0.0.0.0} for all interfaces. */
        public Builder host(String host) {
            this.host = Objects.requireNonNull(host, "host");
            return this;
        }

        /** The port; 0 picks a free one (see {@link WebhookHttpServer#port()}). */
        public Builder port(int port) {
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("port must be between 0 and 65535");
            }
            this.port = port;
            return this;
        }

        /** The path prefix: starts with '/', no trailing '/'. */
        public Builder basePath(String basePath) {
            if (basePath == null || !basePath.startsWith("/") || basePath.endsWith("/")) {
                throw new IllegalArgumentException(
                        "basePath must start with '/' and not end with '/', for example /operaton-webhooks");
            }
            this.basePath = basePath;
            return this;
        }

        /** The number of request threads. */
        public Builder threads(int threads) {
            if (threads < 1) {
                throw new IllegalArgumentException("threads must be at least 1");
            }
            this.threads = threads;
            return this;
        }

        /** How long a client may take to send the request body; a slower one is disconnected. Default 10 s. */
        public Builder requestTimeout(Duration requestTimeout) {
            if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
                throw new IllegalArgumentException("requestTimeout must be positive");
            }
            this.requestTimeout = requestTimeout;
            return this;
        }

        /**
         * Creates the server (bound, not yet started).
         *
         * @throws IOException when the address cannot be bound
         */
        public WebhookHttpServer build() throws IOException {
            return new WebhookHttpServer(this);
        }
    }
}
