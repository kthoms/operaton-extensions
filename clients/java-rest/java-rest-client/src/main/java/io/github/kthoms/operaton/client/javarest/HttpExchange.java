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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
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

    /** Reads the bodies. A daemon thread per exchange in flight, ended after 5 s without work. */
    private static final ExecutorService READERS =
            new ThreadPoolExecutor(0, Integer.MAX_VALUE, 5, TimeUnit.SECONDS, new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "operaton-rest-client-reader");
                thread.setDaemon(true);
                // the thread outlives the call: it must not keep the application of the caller loaded
                thread.setContextClassLoader(null);
                return thread;
            });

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

        /** As {@link #json(ObjectMapper, TypeReference)}, with the mapper the client's operations use. */
        public <T> T json(ApiClient client, TypeReference<T> type) throws ApiException {
            return json(client.mapperInUse(), type);
        }

        /** As {@link #json(ObjectMapper, Class)}, with the mapper the client's operations use. */
        public <T> T json(ApiClient client, Class<T> type) throws ApiException {
            return json(client.mapperInUse(), type);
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
     * Sends a request the way the generated operations do: with the client's request interceptor, authentication, read timeout and
     * {@code HttpClient}. The order is fixed: the read timeout, then the interceptor of the caller, then the check that the request
     * is still for the base URL of the client, then the authentication. So neither an interceptor nor a typed URL can carry the
     * credentials to another origin, and an interceptor cannot remove them.
     *
     * @param operation a name for error messages, for example {@code createDeployment}
     * @param request the request without timeout and authentication, for example
     *     {@code HttpRequest.newBuilder(URI.create(client.getBaseUri() + "/deployment/create"))}
     * @return the answer, always with a 2xx status
     * @throws ApiException for every other status and for every failure to send or to read; code 400, with nothing sent, when the
     *     request is not for the base URL of the client or when the interceptor sets something the HTTP client refuses (the
     *     message never shows a header value)
     */
    public static Answer send(ApiClient client, String operation, HttpRequest.Builder request) throws ApiException {
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(request, "request");
        // every setting is read once: a setter called while this call runs does not change it half way
        Duration timeout = client.getReadTimeout();
        Consumer<HttpRequest.Builder> interceptor = client.getRequestInterceptor();
        Consumer<HttpRequest.Builder> authentication = client.authentication();
        HttpClient http = client.getHttpClient();
        if (timeout != null) {
            request.timeout(timeout);
        }
        if (interceptor != null) {
            String contentType = contentTypeOf(request, operation);
            apply(interceptor, request, operation, "the request interceptor");
            String after = contentTypeOf(request, operation);
            if (contentType != null
                    && !contentType.equals(after)
                    && (after == null
                            || mediaType(contentType).startsWith("multipart/")
                            || !mediaType(contentType).equals(mediaType(after)))) {
                throw new ApiException(
                        400,
                        operation
                                + ": the request interceptor changed the Content-Type, which the client set for the body:"
                                + " another type would damage the body");
            }
        }
        requireBaseUrl(client, operation, request);
        if (authentication != null) {
            apply(authentication, request, operation, "the authentication");
        }
        HttpRequest built;
        try {
            built = request.build();
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new ApiException(400, operation + ": the request cannot be built: " + e.getMessage());
        }
        return execute(http, built, timeout, operation);
    }

    /**
     * A caller's {@code Content-Type} must not damage the body the client wrote: {@code application/json} on an upload would send
     * the file without its boundary, and a form or text type on a JSON operation would make the engine read the JSON as that. It is
     * accepted when the request has none yet, or when it has the same media type and that is not a multipart one (parameters such
     * as {@code charset} may differ).
     *
     * @throws ApiException (code 400, names the header only) when it would not fit
     */
    static void requireBodyTypeKept(HttpRequest.Builder request, String value) throws ApiException {
        String set;
        try {
            set = request.build().headers().firstValue("Content-Type").orElse(null);
        } catch (IllegalStateException | IllegalArgumentException e) {
            return; // no URI or method yet: nothing was written that the type could damage
        }
        if (set == null) {
            return;
        }
        if (mediaType(set).startsWith("multipart/") || !mediaType(set).equals(mediaType(value))) {
            throw new ApiException(
                    400,
                    "The header 'Content-Type' cannot be replaced: the client sets the type of the body of this operation,"
                            + " and another one would damage the body");
        }
    }

    private static String mediaType(String contentType) {
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon))
                .strip()
                .toLowerCase(java.util.Locale.ROOT);
    }

    private static String contentTypeOf(HttpRequest.Builder request, String operation) throws ApiException {
        try {
            return request.build().headers().firstValue("Content-Type").orElse(null);
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new ApiException(400, operation + ": the request has no valid URI or method");
        }
    }

    /** Runs what changes the request; a refusal of the JDK can carry the value of a header, so it is replaced, not passed on. */
    private static void apply(
            Consumer<HttpRequest.Builder> change, HttpRequest.Builder request, String operation, String what)
            throws ApiException {
        try {
            change.accept(request);
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    400,
                    operation + ": " + what + " set a header or another part that the HTTP client refuses (the HTTP"
                            + " client's message is not shown: it can contain a secret)");
        }
    }

    /**
     * What the generated operations call to write a JSON body: the client's own mapper, which is never handed out.
     *
     * @throws ApiException if the value cannot be written (for example a date without a time zone, {@code NaN}, an unpaired
     *     surrogate); nothing is sent
     */
    public static byte[] jsonBody(ApiClient client, Object value) throws ApiException {
        ObjectMapper mapper = client.mapperInUse();
        byte[] json;
        try {
            json = mapper.writeValueAsBytes(value);
        } catch (IOException | IllegalArgumentException e) {
            throw new ApiException(e);
        }
        // Jackson writes an unpaired surrogate as a \\uD800 escape: the engine would read it back as a character that
        // no database
        // keeps, so a name with one would name another object. Every text of the body is checked, whatever wrote it.
        try (com.fasterxml.jackson.core.JsonParser parser = mapper.getFactory().createParser(json)) {
            for (com.fasterxml.jackson.core.JsonToken token = parser.nextToken();
                    token != null;
                    token = parser.nextToken()) {
                if (token == com.fasterxml.jackson.core.JsonToken.VALUE_STRING
                        || token == com.fasterxml.jackson.core.JsonToken.FIELD_NAME) {
                    ApiClient.requireEncodable(parser.getText());
                }
            }
        } catch (IOException e) {
            throw new ApiException(e);
        }
        return json;
    }

    /**
     * The credentials of the client go only to the base URL it was configured with: the request must be for the same scheme, host and
     * port, below the same path, and with no dot segments (an HTTP client does not resolve them, a server may). A URL taken from an
     * answer ({@code links[].href}) or typed wrongly cannot carry them elsewhere, or around the check for plain http. The message
     * shows host, port and path only: never user info or the query.
     */
    private static void requireBaseUrl(ApiClient client, String operation, HttpRequest.Builder request)
            throws ApiException {
        java.net.URI target;
        try {
            target = request.build().uri();
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new ApiException(400, operation + ": the request has no valid URI");
        }
        java.net.URI base = java.net.URI.create(client.getBaseUri());
        boolean same = target.getScheme() != null
                && target.getScheme().equalsIgnoreCase(base.getScheme())
                && target.getHost() != null
                && target.getHost().equalsIgnoreCase(base.getHost())
                && port(target) == port(base)
                && target.getRawUserInfo() == null;
        String path = target.getRawPath() == null ? "" : target.getRawPath();
        String basePath = base.getRawPath() == null ? "" : base.getRawPath();
        boolean below = path.equals(basePath) || path.startsWith(basePath + "/");
        boolean dots = java.util.Arrays.stream(path.split("/", -1)).anyMatch(HttpExchange::isDotSegment);
        if (!same || !below || dots) {
            throw new ApiException(
                    400,
                    operation + ": the request is not for the base URL of this client (" + describe(target)
                            + "): the credentials are sent only to the base URL, below its path and without dot segments");
        }
    }

    /** {@code .} or {@code ..}, also percent-encoded and with path parameters ({@code ..;a=b}), which servers drop. */
    private static boolean isDotSegment(String segment) {
        String bare = segment;
        int semicolon = bare.indexOf(';');
        if (semicolon >= 0) {
            bare = bare.substring(0, semicolon);
        }
        bare = bare.replaceAll("(?i)%2e", ".");
        return bare.equals(".") || bare.equals("..");
    }

    /** Scheme, host, port and path of a URI: no user info and no query (a filter can carry values that do not belong in a log). */
    private static String describe(java.net.URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost();
        return uri.getScheme() + "://" + host + (uri.getPort() == -1 ? "" : ":" + uri.getPort())
                + (uri.getRawPath() == null ? "" : uri.getRawPath());
    }

    private static int port(java.net.URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return uri.getScheme().equalsIgnoreCase("https") ? 443 : 80;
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
        String target = request.method() + " " + describe(request.uri());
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
        if (timeout != null
                && (request.timeout().isEmpty() || request.timeout().get().compareTo(timeout) > 0)) {
            // the wait for the headers is bounded too, also for a request that was built without a timeout of its own
            request = HttpRequest.newBuilder(request, (name, value) -> true)
                    .timeout(timeout)
                    .build();
        }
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
        ByteArrayOutputStream read = new ByteArrayOutputStream();
        // The body is read by another thread and waited for here: the wait ends at the deadline and at an interrupt of
        // the caller.
        // (Blocking in the JDK's body stream drops an interrupt on Java 17.)
        Future<?> reading = READERS.submit(() -> {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) {
                synchronized (read) {
                    read.write(chunk, 0, n);
                }
            }
            return null;
        });
        IOException failure = null;
        boolean timedOut = false;
        InterruptedException interrupted = null;
        try {
            try {
                if (timeout == null) {
                    reading.get();
                } else {
                    reading.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                }
            } catch (TimeoutException e) {
                if (reading.isDone() && !reading.isCancelled()) {
                    reading.get(); // the last byte arrived at the deadline: a complete answer is not a timeout
                } else {
                    timedOut = true;
                }
            }
        } catch (InterruptedException e) {
            interrupted = e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            failure = cause instanceof IOException
                    ? (IOException) cause
                    : new IOException("reading the answer failed", cause);
        }
        if (timedOut || interrupted != null) {
            reading.cancel(true);
        }
        try {
            in.close(); // also ends a read that is still blocked
        } catch (IOException e) {
            if (failure == null && !timedOut && interrupted == null) {
                failure = e;
            } else if (failure != null) {
                failure.addSuppressed(e);
            }
        }
        byte[] raw;
        synchronized (read) {
            raw = read.toByteArray();
        }
        int status = response.statusCode();
        HttpHeaders headers = response.headers();
        if (failure != null || timedOut || interrupted != null) {
            IOException cause;
            String what;
            if (interrupted != null) {
                Thread.currentThread().interrupt(); // the caller's cancel signal is kept
                cause = new java.io.InterruptedIOException("the thread was interrupted while reading the answer");
                cause.initCause(interrupted);
                what = "was interrupted";
            } else if (timedOut) {
                cause = new HttpTimeoutException(
                        "the read timeout of " + timeout + " ran out while reading the answer");
                what = "timed out";
            } else {
                cause = failure;
                what = "could not be read completely";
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
