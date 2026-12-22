/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;

/**
 * One HTTP exchange of the generated operations: sends the request, reads the whole answer into memory and hands it over as an
 * {@link Answer}. It is public because the generated operations call it; you call it for a request the OpenAPI document cannot
 * express (a deployment of several files, see the README), with {@link #send(ApiClient, String, HttpRequest.Builder)}.
 *
 * <ul>
 *   <li>The read timeout bounds the whole exchange, the body included: when it runs out, the {@link ApiException} has an
 *       {@link HttpTimeoutException} as cause.
 *   <li>The status is never lost: whatever fails after the answer has arrived (a truncated or not decodable body, a body that is not
 *       what the operation returns) raises an {@link ApiException} with the status, the headers, the body as far as it was read, and
 *       the cause.
 *   <li>Every answer outside 2xx raises an {@link ApiException}; redirects are not followed by {@link OperatonClientConfig}'s
 *       clients, so a 3xx is such an answer too.
 * </ul>
 */
public final class HttpExchange {

    /** Closes the stream of an answer whose deadline ran out. Its one daemon thread ends after 5 s without work. */
    private static final ScheduledExecutorService WATCHDOG = watchdog();

    private static ScheduledExecutorService watchdog() {
        java.util.concurrent.ScheduledThreadPoolExecutor executor =
                new java.util.concurrent.ScheduledThreadPoolExecutor(1, task -> {
                    Thread thread = new Thread(task, "operaton-rest-client-timeout");
                    thread.setDaemon(true);
                    return thread;
                });
        executor.setKeepAliveTime(5, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    private HttpExchange() {
        throw new AssertionError("static methods only");
    }

    /** The answer, read completely. */
    public static final class Answer {
        private final String operation;
        private final String request;
        private final int status;
        private final HttpHeaders headers;
        private final byte[] body;

        Answer(String operation, String request, int status, HttpHeaders headers, byte[] body) {
            this.operation = operation;
            this.request = request;
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        public int status() {
            return status;
        }

        public HttpHeaders headers() {
            return headers;
        }

        /** The body as it arrived (gzip decoded); empty if there was none. */
        public byte[] body() {
            return body.clone();
        }

        /**
         * The body as text: in the charset of the answer's {@code Content-Type} when it names a known one, otherwise UTF-8. Bytes
         * that are not valid in that charset become replacement characters: the text of an error is never dropped.
         */
        public String bodyText() {
            try {
                return binary().text();
            } catch (IllegalArgumentException unknownCharset) {
                return new String(body, StandardCharsets.UTF_8);
            }
        }

        /** The body as a file with the name and the media type of the answer's headers. */
        public BinaryContent binary() {
            return BinaryContent.fromResponse(headers, body);
        }

        /**
         * The body as text, in the charset of its {@code Content-Type} if it names one, otherwise UTF-8.
         *
         * @throws ApiException if the charset is unknown (with the status, the headers and the body)
         */
        public String text() throws ApiException {
            try {
                return binary().text();
            } catch (IllegalArgumentException e) {
                throw unreadable(e);
            }
        }

        /**
         * The body read as JSON.
         *
         * @return the value, or null for the status 204 (no content) with no body
         * @throws ApiException if the body is empty (with any other status), is the JSON null, does not fit the type, is not valid UTF-8 JSON, or its
         *     {@code Content-Type} names an unknown charset: an unreadable answer is never an empty result
         */
        public <T> T json(ObjectMapper mapper, TypeReference<T> type) throws ApiException {
            if (status == 204 && body.length == 0) {
                return null; // "no content" is the engine's way to say there is no result (for example completing a
                // task)
            }
            if (body.length == 0 || bodyText().isBlank()) {
                throw unreadable(new IOException("the answer has no body"));
            }
            text(); // an unknown charset in the Content-Type is an unreadable answer
            T value;
            try {
                value = mapper.readValue(body, type);
            } catch (IOException e) {
                throw unreadable(e);
            }
            if (value == null) {
                throw unreadable(new IOException("the answer is the JSON null"));
            }
            return value;
        }

        /**
         * The body read as JSON.
         *
         * @return the value, or null for the status 204 (no content) with no body
         * @throws ApiException if the body is empty (with any other status), is the JSON null, does not fit the type, is not valid UTF-8 JSON, or its
         *     {@code Content-Type} names an unknown charset: an unreadable answer is never an empty result
         */
        public <T> T json(ObjectMapper mapper, Class<T> type) throws ApiException {
            if (status == 204 && body.length == 0) {
                return null; // "no content" is the engine's way to say there is no result (for example completing a
                // task)
            }
            if (body.length == 0 || bodyText().isBlank()) {
                throw unreadable(new IOException("the answer has no body"));
            }
            text(); // an unknown charset in the Content-Type is an unreadable answer
            T value;
            try {
                value = mapper.readValue(body, type);
            } catch (IOException e) {
                throw unreadable(e);
            }
            if (value == null) {
                throw unreadable(new IOException("the answer is the JSON null"));
            }
            return value;
        }

        /**
         * For an operation without a return value: a 2xx answer that is a web page (a login page of a proxy or gateway) is an error,
         * the engine never answers HTML there.
         */
        public void requireNoWebPage() throws ApiException {
            String type = headers.firstValue("Content-Type").orElse("");
            if (type.toLowerCase(java.util.Locale.ROOT).startsWith("text/html")) {
                throw unreadable(new IOException(
                        "a web page (Content-Type " + type + ") was answered where the engine answers no body"));
            }
        }

        private ApiException unreadable(Exception cause) {
            String text = bodyText();
            return new ApiException(
                    operation + ": the answer to " + request + " cannot be read (status " + status + ", " + cause
                            + "): " + abbreviate(text),
                    cause,
                    status,
                    headers,
                    text);
        }

        /** The exception for an answer outside 2xx. */
        ApiException failure() {
            String text = bodyText();
            return new ApiException(
                    operation + " call failed with: " + status + " - " + (text.isEmpty() ? "[no body]" : text),
                    status,
                    headers,
                    text);
        }
    }

    /**
     * Sends a request the way the generated operations do: with the client's authentication (its request interceptor), read timeout
     * and {@code HttpClient}.
     *
     * @param operation a name for error messages, for example {@code createDeployment}
     * @param request the request without timeout and authentication, for example
     *     {@code HttpRequest.newBuilder(URI.create(client.getBaseUri() + "/deployment/create"))}
     * @return the answer, always with a 2xx status
     * @throws ApiException for every other status and for every failure to send or to read
     */
    public static Answer send(ApiClient client, String operation, HttpRequest.Builder request) throws ApiException {
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(request, "request");
        if (client.getReadTimeout() != null) {
            request.timeout(client.getReadTimeout());
        }
        if (client.getRequestInterceptor() != null) {
            client.getRequestInterceptor().accept(request);
        }
        return execute(client.getHttpClient(), request.build(), client.getReadTimeout(), operation);
    }

    /**
     * Sends a built request (what the generated operations call).
     *
     * @param timeout the bound of the whole exchange, null for none
     * @return the answer, always with a 2xx status
     * @throws ApiException for every other status and for every failure to send or to read
     */
    public static Answer execute(HttpClient client, HttpRequest request, Duration timeout, String operation)
            throws ApiException {
        Answer answer = exchange(client, request, timeout, operation);
        if (answer.status() / 100 != 2) {
            throw answer.failure();
        }
        return answer;
    }

    private static Answer exchange(HttpClient client, HttpRequest request, Duration timeout, String operation)
            throws ApiException {
        java.net.URI uri = request.uri();
        // without the query: filters can carry values that do not belong in a log
        String target = request.method() + " " + uri.getScheme() + "://" + uri.getRawAuthority() + uri.getRawPath();
        if (client.followRedirects() != java.net.http.HttpClient.Redirect.NEVER) {
            // a client that follows redirects would forward the credentials and the variables to wherever the answer
            // points
            throw new ApiException(
                    operation + ": " + target + " was not sent: the HttpClient follows redirects ("
                            + client.followRedirects() + "); build it with followRedirects(NEVER)",
                    0,
                    null,
                    null);
        }
        long deadline = timeout == null ? 0 : System.nanoTime() + timeout.toNanos();
        HttpResponse<InputStream> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new ApiException(operation + ": " + target + " failed: " + reason(e), e, 0, null, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(operation + ": " + target + " was interrupted", e, 0, null, null);
        }

        InputStream in = response.body();
        AtomicBoolean timedOut = new AtomicBoolean();
        AtomicReference<IOException> closeFailure = new AtomicReference<>();
        ScheduledFuture<?> watchdog = null;
        if (timeout != null) {
            long remaining = Math.max(0, deadline - System.nanoTime());
            watchdog = WATCHDOG.schedule(
                    () -> {
                        timedOut.set(true);
                        try {
                            in.close();
                        } catch (IOException e) {
                            closeFailure.set(e);
                        }
                    },
                    remaining,
                    TimeUnit.NANOSECONDS);
        }
        ByteArrayOutputStream read = new ByteArrayOutputStream();
        IOException failure = null;
        try {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) {
                read.write(chunk, 0, n);
            }
        } catch (IOException e) {
            failure = e;
        } finally {
            if (watchdog != null) {
                watchdog.cancel(false);
            }
        }
        try {
            in.close();
        } catch (IOException e) {
            if (failure == null) {
                failure = e;
            } else {
                failure.addSuppressed(e);
            }
        }
        byte[] raw = read.toByteArray();
        int status = response.statusCode();
        HttpHeaders headers = response.headers();
        if (failure != null || timedOut.get()) {
            IOException cause;
            String what;
            if (timedOut.get()) {
                cause = new HttpTimeoutException(
                        "the read timeout of " + timeout + " ran out while reading the answer");
                if (failure != null) {
                    cause.addSuppressed(failure);
                }
                what = "timed out";
            } else {
                cause = failure;
                what = "could not be read completely";
            }
            if (closeFailure.get() != null) {
                cause.addSuppressed(closeFailure.get());
            }
            String partial = new String(raw, StandardCharsets.UTF_8);
            throw new ApiException(
                    operation + ": the answer to " + target + " (status " + status + ") " + what + ": " + cause,
                    cause,
                    status,
                    headers,
                    partial);
        }
        byte[] body = raw;
        if (headers.firstValue("Content-Encoding")
                        .map(v -> v.toLowerCase(java.util.Locale.ROOT).contains("gzip"))
                        .orElse(false)
                && raw.length > 0) {
            try (InputStream gunzip = new GZIPInputStream(new ByteArrayInputStream(raw))) {
                body = gunzip.readAllBytes();
            } catch (IOException e) {
                String text = new String(raw, StandardCharsets.UTF_8);
                throw new ApiException(
                        operation + ": the answer to " + target + " (status " + status + ") is not valid gzip: " + e
                                + ": " + abbreviate(text),
                        e,
                        status,
                        headers,
                        text);
            }
        }
        return new Answer(operation, target, status, headers, body);
    }

    /**
     * Names why a connection failed: the JDK often wraps the reason (a {@code ConnectException} without a message for a refused
     * connection, an {@code UnresolvedAddressException} for an unknown host, an {@code SSLHandshakeException} for TLS), and a
     * name that is tried on IPv4 and IPv6 adds causes. Every class and message of the cause chain is listed.
     */
    static String reason(Throwable failure) {
        StringBuilder text = new StringBuilder();
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Throwable t = failure; t != null && seen.add(t); t = t.getCause()) {
            if (text.length() > 0) {
                text.append(" <- ");
            }
            text.append(t.getClass().getSimpleName());
            if (t.getMessage() != null) {
                text.append(": ").append(t.getMessage());
            }
            for (Throwable suppressed : t.getSuppressed()) {
                text.append(" (also ").append(suppressed.getClass().getSimpleName());
                if (suppressed.getMessage() != null) {
                    text.append(": ").append(suppressed.getMessage());
                }
                text.append(')');
            }
        }
        String hint = failure instanceof java.net.http.HttpConnectTimeoutException
                ? "the connection timed out"
                : hasCause(failure, java.nio.channels.UnresolvedAddressException.class)
                                || hasCause(failure, java.net.UnknownHostException.class)
                        ? "the host name cannot be resolved"
                        : hasCause(failure, javax.net.ssl.SSLException.class)
                                ? "the TLS handshake failed"
                                : hasCause(failure, java.net.ConnectException.class)
                                        ? "the connection was refused or could not be opened"
                                        : null;
        return hint == null ? text.toString() : hint + " (" + text + ")";
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Throwable t = failure; t != null && seen.add(t); t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }

    private static String abbreviate(String text) {
        return text.length() > 300 ? text.substring(0, 300) + "..." : text;
    }
}
