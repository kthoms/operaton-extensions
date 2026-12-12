/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.callback;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
 * A small HTTP server for engines without a web container: it serves {@code <basePath>/<config>} with
 * an {@link SmsCallbackHandler}, using the JDK's {@code com.sun.net.httpserver}. Plain HTTP; put a
 * reverse proxy in front of it for TLS and exposure to the internet. Binds to the loopback address
 * by default. A request body is read for at most {@code requestTimeout} (default 10 s) and up to
 * {@value #MAX_BODY_BYTES} bytes; a slower client is disconnected, so it cannot hold a worker thread. The time
 * the JDK server spends on the request line and headers is not bounded by this class (the JDK system property
 * {@code sun.net.httpserver.maxReqTime} or the reverse proxy bounds it). Thread-safe; {@link #close()} stops it.
 */
public final class SmsCallbackHttpServer implements AutoCloseable {

    /** The largest callback body accepted. */
    public static final int MAX_BODY_BYTES = 64 * 1024;

    private static final Logger LOG = LoggerFactory.getLogger(SmsCallbackHttpServer.class);

    private final SmsCallbackHandler handler;
    private final HttpServer server;
    private final ExecutorService executor;
    private final ScheduledExecutorService watchdog;
    private final String basePath;
    private final Duration requestTimeout;

    private SmsCallbackHttpServer(Builder b) throws IOException {
        this.handler = b.handler;
        this.basePath = b.basePath;
        this.requestTimeout = b.requestTimeout;
        this.server = HttpServer.create(new InetSocketAddress(b.host, b.port), 0);
        AtomicInteger counter = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(b.threads, runnable -> {
            Thread thread = new Thread(runnable, "operaton-sms-callback-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "operaton-sms-callback-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.createContext(basePath + "/", this::serve);
    }

    public static Builder builder(SmsCallbackHandler handler) {
        return new Builder(handler);
    }

    public void start() {
        server.start();
        LOG.info("SMS callback server listening on {}{}/<config>", server.getAddress(), basePath);
    }

    /** The bound port (useful with port 0). */
    public int port() {
        return server.getAddress().getPort();
    }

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
            SmsCallbackHandler.Response response;
            try {
                response = handle(exchange);
            } catch (IOException | RuntimeException e) {
                LOG.error("SMS callback server could not read or answer a request", e);
                response = new SmsCallbackHandler.Response(
                        500, "{\"result\":\"internal_error\",\"detail\":\"the request could not be processed\"}");
            }
            if (response == null) {
                return; // the body did not arrive in time and the connection is closed: nobody to answer
            }
            byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(response.status(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }

    private SmsCallbackHandler.Response handle(HttpExchange exchange) throws IOException {
        String config = exchange.getRequestURI().getPath().substring(basePath.length() + 1);
        if (config.isEmpty() || config.indexOf('/') >= 0) {
            return new SmsCallbackHandler.Response(
                    404, "{\"result\":\"unknown_config\",\"detail\":\"no SMS callback endpoint of this name\"}");
        }
        AtomicBoolean timedOut = new AtomicBoolean();
        ScheduledFuture<?> deadline = watchdog.schedule(
                () -> {
                    timedOut.set(true);
                    LOG.warn(
                            "SMS callback from {} did not send its body within {}; connection closed",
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
            body = in.readNBytes(MAX_BODY_BYTES + 1);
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
        if (timedOut.get()) {
            return null;
        }
        if (body.length > MAX_BODY_BYTES) {
            return new SmsCallbackHandler.Response(
                    413, "{\"result\":\"too_large\",\"detail\":\"the callback body exceeds 64 KiB\"}");
        }
        return handler.handle(new CallbackRequest(
                config,
                exchange.getRequestMethod(),
                exchange.getRequestHeaders(),
                exchange.getRequestURI().getRawQuery(),
                new String(body, StandardCharsets.UTF_8)));
    }

    /**
     * Builder; defaults: 127.0.0.1, port 8089, base path {@code /operaton-sms/callbacks}, 4 threads, request
     * timeout 10 s.
     */
    public static final class Builder {
        private final SmsCallbackHandler handler;
        private String host = "127.0.0.1";
        private int port = 8089;
        private String basePath = "/operaton-sms/callbacks";
        private int threads = 4;
        private Duration requestTimeout = Duration.ofSeconds(10);

        private Builder(SmsCallbackHandler handler) {
            this.handler = Objects.requireNonNull(handler, "handler");
        }

        public Builder host(String host) {
            this.host = Objects.requireNonNull(host, "host");
            return this;
        }

        /** The port; 0 picks a free one. */
        public Builder port(int port) {
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("port must be between 0 and 65535");
            }
            this.port = port;
            return this;
        }

        /** Starts with '/', no trailing '/'. */
        public Builder basePath(String basePath) {
            if (basePath == null || !basePath.startsWith("/") || basePath.endsWith("/")) {
                throw new IllegalArgumentException("basePath must start with '/' and not end with '/'");
            }
            this.basePath = basePath;
            return this;
        }

        public Builder threads(int threads) {
            if (threads < 1) {
                throw new IllegalArgumentException("threads must be at least 1");
            }
            this.threads = threads;
            return this;
        }

        /** How long a client may take to send the request body; a slower one is disconnected. */
        public Builder requestTimeout(Duration requestTimeout) {
            if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
                throw new IllegalArgumentException("requestTimeout must be positive");
            }
            this.requestTimeout = requestTimeout;
            return this;
        }

        /** Creates the server, bound but not started. */
        public SmsCallbackHttpServer build() throws IOException {
            return new SmsCallbackHttpServer(this);
        }
    }
}
