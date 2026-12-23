/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.kthoms.operaton.connector.a2a.internal.Json;
import io.github.kthoms.operaton.connector.a2a.internal.LongText;
import io.github.kthoms.operaton.connector.a2a.internal.MessagePasses;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The A2A client: reads Agent Cards and makes JSON-RPC calls (A2A 1.0, JSON-RPC binding) to the
 * named connections or to a plain URL. Holds the connections, a small Agent Card cache and the counter
 * of the default messageIds sent per run of a job; it has no other state and is thread-safe.
 */
public final class A2aService {

    /** The A2A protocol version this client speaks and sends in {@code A2A-Version}. */
    public static final String A2A_VERSION = "1.0";

    private static final Logger LOG = LoggerFactory.getLogger(A2aService.class);
    private static final String WELL_KNOWN = "/.well-known/agent-card.json";
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_ERROR_BODY_CHARS = 200;
    private static final Set<String> RESERVED_HEADERS =
            Set.of("authorization", "content-type", "accept", "a2a-version", "host", "content-length", "connection");

    /** Where a call goes: the connection (credentials) and the Agent Card URL. */
    record Target(String name, A2aConnection connection, URI cardUri) {}

    /** The JSON-RPC endpoint an Agent Card announces. */
    record Endpoint(URI rpcUri, String tenant) {}

    private record CachedEndpoint(Endpoint endpoint, Instant expires) {}

    private final Map<String, A2aConnection> connections = new LinkedHashMap<>();
    private final List<URI> allowedUrls = new ArrayList<>();
    private final Duration defaultWaitTimeout;
    private final Duration defaultPollInterval;
    private final Duration cardCacheTtl;
    private final int maxResultChars;
    private final int stringVariableLimit;
    private final Clock clock;
    private final Map<String, HttpClient> clients = new ConcurrentHashMap<>();
    private final Map<String, CachedEndpoint> cards = new ConcurrentHashMap<>();
    private final MessagePasses messagePasses = new MessagePasses();

    /**
     * @param connections the named connections (copied and validated)
     * @param allowedUrls URL prefixes (origin plus optional path) that the {@code url} input may call; empty
     *     refuses every direct {@code url} call, only the named connections remain
     * @param defaultWaitTimeout how long a send waits for the task to settle when the task says nothing
     * @param defaultPollInterval pause between two GetTask calls when the task says nothing
     * @param cardCacheTtl how long an Agent Card is reused; zero disables the cache
     * @param maxResultChars largest text a call may put into one output
     * @param clock time source
     * @throws A2aException if a connection or a value is invalid
     */
    public A2aService(
            Map<String, A2aConnection> connections,
            List<String> allowedUrls,
            Duration defaultWaitTimeout,
            Duration defaultPollInterval,
            Duration cardCacheTtl,
            int maxResultChars,
            Clock clock) {
        this(
                connections,
                allowedUrls,
                defaultWaitTimeout,
                defaultPollInterval,
                cardCacheTtl,
                maxResultChars,
                clock,
                LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text the delegate and the error variables store as a string variable,
     *     1 to 4000: 2000 is the width of the engine's text column on Oracle, 4000 on the other databases; longer
     *     text is stored as a JSON object value (needs Spin JSON in the engine)
     * @see #A2aService(Map, List, Duration, Duration, Duration, int, Clock)
     * @throws A2aException if a connection or a value is invalid, including a limit outside 1 to 4000
     */
    public A2aService(
            Map<String, A2aConnection> connections,
            List<String> allowedUrls,
            Duration defaultWaitTimeout,
            Duration defaultPollInterval,
            Duration cardCacheTtl,
            int maxResultChars,
            Clock clock,
            int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        requirePositive(defaultWaitTimeout, "default-wait-timeout");
        requirePositive(defaultPollInterval, "default-poll-interval");
        if (cardCacheTtl == null || cardCacheTtl.isNegative()) {
            throw new A2aException("card-cache-ttl must be zero or a positive duration");
        }
        if (maxResultChars < 1) {
            throw new A2aException("max-result-chars must be at least 1");
        }
        connections.forEach((name, connection) -> {
            if (connection == null) {
                throw new A2aException("A2A connection '" + name + "' has no settings");
            }
            A2aConnection snapshot = new A2aConnection(connection);
            snapshot.validate(name);
            this.connections.put(name, snapshot);
        });
        if (allowedUrls == null) {
            throw new A2aException("allowed-urls must not be null");
        }
        for (String allowed : allowedUrls) {
            if (allowed == null || allowed.isBlank()) {
                throw new A2aException("allowed-urls contains a blank entry");
            }
            URI uri = A2aConnection.parseHttpUrl(allowed, "allowed-urls entry");
            if (uri.getRawQuery() != null || uri.getFragment() != null) {
                throw new A2aException("allowed-urls entry must not have a query or fragment: " + allowed);
            }
            this.allowedUrls.add(uri.normalize());
        }
        this.defaultWaitTimeout = defaultWaitTimeout;
        this.defaultPollInterval = defaultPollInterval;
        this.cardCacheTtl = cardCacheTtl;
        this.maxResultChars = maxResultChars;
        this.clock = clock;
    }

    public Duration defaultWaitTimeout() {
        return defaultWaitTimeout;
    }

    public Duration defaultPollInterval() {
        return defaultPollInterval;
    }

    /** The longest text the delegate and the error variables store as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    public int maxResultChars() {
        return maxResultChars;
    }

    /** The counter of the default messageIds derived in a job, per run of the job; this engine's own. */
    MessagePasses messagePasses() {
        return messagePasses;
    }

    /** Finds the target of a call: exactly one of a connection name or a URL. */
    Target resolve(String connectionName, String url) {
        boolean named = connectionName != null && !connectionName.isBlank();
        boolean direct = url != null && !url.isBlank();
        if (named == direct) {
            throw new A2aException("Name exactly one of 'connection' (a configured A2A connection) or 'url' "
                    + "(an agent without credentials)");
        }
        if (named) {
            A2aConnection connection = connections.get(connectionName.trim());
            if (connection == null) {
                throw new A2aException(
                        "There is no A2A connection '" + connectionName + "'; configured: " + connections.keySet());
            }
            return new Target(connectionName.trim(), connection, cardUri(connection.getUrl()));
        }
        A2aConnection ad = new A2aConnection();
        ad.setUrl(url.trim());
        ad.validate("url");
        URI card = cardUri(ad.getUrl());
        if (allowedUrls.isEmpty()) {
            throw new A2aException(
                    "The input 'url' is refused: no allowed-urls are configured, so a process may "
                            + "call only the named connections. List the agent's origin in allowed-urls "
                            + "(operaton.extensions.connector.a2a.allowed-urls or A2aPlugin.setAllowedUrls) or use a connection");
        }
        if (!allowed(card)) {
            throw new A2aException("The agent URL " + card + " is not covered by allowed-urls " + allowedUrls);
        }
        return new Target(null, ad, card);
    }

    /** Whether {@code uri} is on the origin of an allowed URL and below its path. */
    private boolean allowed(URI uri) {
        requireNoEncodedPathTricks(uri);
        URI normalized = uri.normalize();
        String path = normalized.getPath() == null ? "" : normalized.getPath();
        for (URI entry : allowedUrls) {
            String prefix = entry.getPath() == null ? "" : entry.getPath();
            if (prefix.endsWith("/")) {
                prefix = prefix.substring(0, prefix.length() - 1);
            }
            if (sameOrigin(entry, normalized)
                    && (prefix.isEmpty() || path.equals(prefix) || path.startsWith(prefix + "/"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The allowed-urls check compares the decoded path but the raw path is sent, so a segment that is a dot segment
     * once decoded ({@code %2e%2e}) or an encoded slash ({@code %2f}) would pass a prefix and be resolved by the agent's
     * server or a proxy to another path (RFC 3986 section 5.2.4): both are refused. Plain {@code .} and {@code ..}
     * segments are removed by {@link URI#normalize()} before the comparison, and the card is requested at the
     * normalized path.
     */
    private static void requireNoEncodedPathTricks(URI uri) {
        String raw = uri.getRawPath() == null ? "" : uri.getRawPath();
        for (String segment : raw.split("/", -1)) {
            if (segment.indexOf('%') < 0) {
                continue;
            }
            String lower = segment.toLowerCase(Locale.ROOT);
            if (lower.contains("%2f") || lower.contains("%5c")) {
                throw new A2aException("The agent URL " + uri
                        + " is refused: its path contains an encoded slash or backslash (%2f, %5c)");
            }
            String decoded = URI.create("x:/" + segment).getPath().substring(1);
            if (decoded.equals(".") || decoded.equals("..")) {
                throw new A2aException(
                        "The agent URL " + uri + " is refused: its path contains an encoded '.' or '..' segment");
            }
        }
    }

    private static URI cardUri(String base) {
        URI uri = A2aConnection.parseHttpUrl(base, "The agent URL");
        String text = uri.toString();
        int query = text.indexOf('?');
        String path = uri.getPath() == null ? "" : uri.getPath();
        if (query >= 0 || uri.getFragment() != null) {
            throw new A2aException("The agent URL must not have a query or fragment: " + base);
        }
        if (path.endsWith(".json")) {
            return uri;
        }
        return URI.create(text.endsWith("/") ? text.substring(0, text.length() - 1) + WELL_KNOWN : text + WELL_KNOWN);
    }

    /** The JSON-RPC endpoint of the agent behind {@code target}; reads the Agent Card unless it is cached. */
    Endpoint endpoint(Target target) {
        String key = target.cardUri() + "|" + (target.name() == null ? "" : target.name());
        CachedEndpoint cached = cards.get(key);
        Instant now = clock.instant();
        if (cached != null && cached.expires().isAfter(now)) {
            return cached.endpoint();
        }
        JsonNode card = getJson(target, target.cardUri(), "Agent Card");
        Endpoint endpoint = selectEndpoint(target, card);
        if (!cardCacheTtl.isZero()) {
            cards.put(key, new CachedEndpoint(endpoint, now.plus(cardCacheTtl)));
        }
        return endpoint;
    }

    private Endpoint selectEndpoint(Target target, JsonNode card) {
        JsonNode interfaces = card.get("supportedInterfaces");
        if (interfaces == null || !interfaces.isArray() || interfaces.isEmpty()) {
            boolean legacy = card.has("protocolVersion") || card.has("preferredTransport") || card.has("url");
            throw new A2aException("The Agent Card at " + target.cardUri() + " declares no supportedInterfaces"
                    + (legacy ? "; it looks like an A2A 0.3 card, this connector implements A2A " + A2A_VERSION : ""));
        }
        StringBuilder offered = new StringBuilder();
        for (JsonNode candidate : interfaces) {
            String binding = Json.text(candidate, "protocolBinding");
            String version = Json.text(candidate, "protocolVersion");
            String url = Json.text(candidate, "url");
            offered.append(binding).append(' ').append(version).append("; ");
            if ("JSONRPC".equals(binding) && A2A_VERSION.equals(version) && url != null) {
                return checkedEndpoint(target, url, Json.text(candidate, "tenant"));
            }
        }
        throw new A2aException("The Agent Card at " + target.cardUri() + " offers no JSONRPC interface for A2A "
                + A2A_VERSION + " (offered: " + offered + ")");
    }

    private Endpoint checkedEndpoint(Target target, String url, String tenant) {
        URI rpc = A2aConnection.parseHttpUrl(url, "The interface url of the Agent Card");
        A2aConnection connection = target.connection();
        if (!sameOrigin(target.cardUri(), rpc)) {
            if (target.name() == null || !connection.isTrustAgentCardEndpoint()) {
                throw new A2aException("The Agent Card of " + describe(target) + " names the endpoint " + rpc
                        + ", which is not on the origin of the agent URL; the call is refused"
                        + (target.name() == null
                                ? ""
                                : ". Set trust-agent-card-endpoint on the connection and list the endpoint in "
                                        + "allowed-urls if that is intended"));
            }
            if (!allowed(rpc)) {
                throw new A2aException("The Agent Card of " + describe(target) + " names the endpoint " + rpc
                        + " on another origin; trust-agent-card-endpoint needs that endpoint to be covered by "
                        + "allowed-urls " + allowedUrls);
            }
        }
        if (connection.hasCredentials()) {
            A2aConnection.requireSecureTransport(
                    rpc, connection.isAllowInsecureHttp(), "A2A connection '" + target.name() + "': ");
        }
        return new Endpoint(rpc, tenant == null || tenant.isBlank() ? null : tenant);
    }

    private static boolean sameOrigin(URI a, URI b) {
        return a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && port(a) == port(b);
    }

    private static int port(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String describe(Target target) {
        return target.name() == null ? target.cardUri().toString() : "connection '" + target.name() + "'";
    }

    /**
     * Calls a JSON-RPC method and returns its {@code result}.
     *
     * @throws A2aProtocolException if the agent answers with a JSON-RPC error
     * @throws A2aException on a transport problem or an answer that is no JSON-RPC response
     */
    JsonNode call(
            Target target, Endpoint endpoint, String method, ObjectNode params, Map<String, String> extraHeaders) {
        ObjectNode request = Json.MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", UUID.randomUUID().toString());
        request.put("method", method);
        request.set("params", params);
        HttpRequest.Builder http = HttpRequest.newBuilder(endpoint.rpcUri())
                .timeout(target.connection().getReadTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("A2A-Version", A2A_VERSION)
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(request), StandardCharsets.UTF_8));
        applyCredentials(target.connection(), http);
        extraHeaders.forEach(http::header);
        Reply reply = send(target, http.build(), method);
        JsonNode body = parseReply(reply, method, target);
        JsonNode error = body.get("error");
        if (error != null && !error.isNull()) {
            throw protocolError(error, target.connection());
        }
        JsonNode result = body.get("result");
        if (result == null || result.isNull()) {
            throw new A2aException("The agent's answer to " + method + " has neither a result nor an error");
        }
        return result;
    }

    private JsonNode getJson(Target target, URI uri, String what) {
        HttpRequest.Builder http = HttpRequest.newBuilder(uri)
                .timeout(target.connection().getReadTimeout())
                .header("Accept", "application/json")
                .header("A2A-Version", A2A_VERSION)
                .GET();
        applyCredentials(target.connection(), http);
        Reply reply = send(target, http.build(), what);
        if (reply.status() / 100 != 2) {
            throw httpError(reply, what, target.connection());
        }
        return Json.parse(reply.body(), "The " + what + " from " + uri);
    }

    private record Reply(int status, String body) {}

    private Reply send(Target target, HttpRequest request, String what) {
        HttpClient client = clients.computeIfAbsent(
                target.name() == null ? "" : target.name(),
                key -> HttpClient.newBuilder()
                        .connectTimeout(target.connection().getConnectTimeout())
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build());
        try {
            HttpResponse<byte[]> response = sendWithin(client, request, info -> new CappedBody(MAX_RESPONSE_BYTES + 1));
            byte[] bytes = response.body();
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new A2aException(
                        "The agent's answer to " + what + " is larger than " + MAX_RESPONSE_BYTES + " bytes");
            }
            return new Reply(response.statusCode(), new String(bytes, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new A2aException(
                    "Cannot reach the agent at " + request.uri() + " for " + what + ": "
                            + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()),
                    e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new A2aException("Interrupted while waiting for the agent at " + request.uri(), e);
        }
    }

    private JsonNode parseReply(Reply reply, String method, Target target) {
        JsonNode body;
        try {
            body = Json.MAPPER.readTree(reply.body());
        } catch (IOException e) {
            if (reply.status() / 100 != 2) {
                throw httpError(reply, method, target.connection());
            }
            throw new A2aException(
                    "The agent's answer to " + method + " is not valid JSON: " + Json.describeJsonError(e));
        }
        if (body != null && body.isObject() && body.has("error")) {
            return body;
        }
        if (reply.status() / 100 != 2) {
            throw httpError(reply, method, target.connection());
        }
        if (body == null || !body.isObject()) {
            throw new A2aException("The agent's answer to " + method + " is not a JSON-RPC response object");
        }
        return body;
    }

    private static A2aException httpError(Reply reply, String what, A2aConnection connection) {
        // redact first: an agent may echo the credentials it received, and the text ends up in an incident
        String redacted = redact(reply.body(), connection);
        String body = redacted.length() > MAX_ERROR_BODY_CHARS
                ? redacted.substring(0, MAX_ERROR_BODY_CHARS) + "..."
                : redacted;
        String hint = reply.status() == 401 || reply.status() == 403
                ? " (the agent rejected the credentials of this connection)"
                : "";
        return new A2aException("The agent answered " + what + " with HTTP " + reply.status() + hint
                + (body.isBlank() ? "" : ": " + body));
    }

    private static A2aProtocolException protocolError(JsonNode error, A2aConnection connection) {
        int code = error.path("code").asInt(0);
        String message = Json.text(error, "message");
        String reason = null;
        JsonNode data = error.get("data");
        if (data != null && data.isArray()) {
            for (JsonNode detail : data) {
                String type = Json.text(detail, "@type");
                if (type != null && type.endsWith("google.rpc.ErrorInfo")) {
                    reason = Json.text(detail, "reason");
                    break;
                }
            }
        }
        return new A2aProtocolException(code, reason, message == null ? "(no message)" : redact(message, connection));
    }

    /** Replaces every credential of the connection in {@code text}, so that no error message can carry one. */
    static String redact(String text, A2aConnection connection) {
        String result = text;
        List<String> secrets = new ArrayList<>();
        secrets.add(connection.getBearerToken());
        secrets.add(connection.getApiKey());
        secrets.addAll(connection.getHeaders().values());
        for (String secret : secrets) {
            if (secret != null && !secret.isBlank()) {
                result = result.replace(secret, "[redacted]");
            }
        }
        return result;
    }

    private static void applyCredentials(A2aConnection connection, HttpRequest.Builder http) {
        if (connection.getBearerToken() != null && !connection.getBearerToken().isBlank()) {
            http.header("Authorization", "Bearer " + connection.getBearerToken());
        }
        if (connection.getApiKey() != null && !connection.getApiKey().isBlank()) {
            http.header(connection.getApiKeyHeader(), connection.getApiKey());
        }
        connection.getHeaders().forEach(http::header);
    }

    /**
     * Rejects a process-supplied header that would add a second value of a connection header (the API key
     * header or a fixed header).
     */
    static void requireNotConnectionHeader(Target target, Map<String, String> inputHeaders) {
        A2aConnection connection = target.connection();
        for (String name : inputHeaders.keySet()) {
            boolean apiKey = connection.getApiKey() != null
                    && !connection.getApiKey().isBlank()
                    && name.equalsIgnoreCase(connection.getApiKeyHeader());
            boolean fixed = connection.getHeaders().keySet().stream().anyMatch(name::equalsIgnoreCase);
            if (apiKey || fixed) {
                throw new A2aException("input headers: the header '" + name + "' is set by the connection "
                        + describe(target) + " and cannot be added to");
            }
        }
    }

    /** Rejects header names the connector sets itself. */
    static void requireSettableHeader(String name, String where) {
        if (name == null || name.isBlank()) {
            throw new A2aException(where + ": a header name is blank");
        }
        if (RESERVED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
            throw new A2aException(
                    where + ": the header '" + name + "' is set by the connector and cannot be overridden");
        }
    }

    private static void requirePositive(Duration value, String what) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new A2aException(what + " must be a positive duration");
        }
    }

    /** Drops cached Agent Cards. */
    public void clearCache() {
        LOG.debug("Clearing the A2A Agent Card cache");
        cards.clear();
    }

    /**
     * Sends {@code request} and waits for the complete answer, body included, for at most the request's
     * timeout. {@code HttpRequest.Builder.timeout} alone only bounds the wait for the response headers, so a
     * server that sends them and then stalls the body would block the calling thread forever.
     *
     * @throws HttpTimeoutException when the whole answer does not arrive in time; the exchange is
     *     cancelled, which closes its connection
     */
    private static <T> HttpResponse<T> sendWithin(
            HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        Duration deadline = request.timeout()
                .orElseThrow(() -> new IllegalArgumentException("the request has no timeout to bound the exchange"));
        return awaitWithin(client.sendAsync(request, handler), deadline);
    }

    /**
     * Waits for {@code exchange} for at most {@code deadline}. The deadline and the completion of the exchange
     * exclude each other: {@link CompletableFuture#cancel} succeeds only on a future that is not complete yet,
     * so an answer that arrived in full at the very moment the deadline passed is returned, never discarded
     * (discarding it would make the caller repeat a request the server has already carried out).
     */
    static <T> HttpResponse<T> awaitWithin(CompletableFuture<HttpResponse<T>> exchange, Duration deadline)
            throws IOException, InterruptedException {
        try {
            return exchange.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (exchange.cancel(true)) {
                throw new HttpTimeoutException("request timed out: no complete response (headers and body) within "
                        + deadline.toMillis() + " ms");
            }
            // lost the race: the exchange completed (or failed) before it could be cancelled, take its outcome
            return outcome(exchange);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw failure(e);
        }
    }

    private static <T> HttpResponse<T> outcome(CompletableFuture<HttpResponse<T>> done)
            throws IOException, InterruptedException {
        try {
            return done.get();
        } catch (ExecutionException e) {
            throw failure(e);
        }
    }

    private static IOException failure(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof IOException io) {
            return io;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        // like HttpClient.send: anything else (a failing body handler, say) is an I/O failure to the caller
        return new IOException("the HTTP exchange failed", cause);
    }

    /** Collects the first {@code keep} bytes of a body, then cancels the rest of it. */
    private static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int keep;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        CappedBody(int keep) {
            this.keep = keep;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                int take = Math.min(buffer.remaining(), keep - bytes.size());
                if (take > 0) {
                    byte[] chunk = new byte[take];
                    buffer.get(chunk);
                    bytes.write(chunk, 0, take);
                }
            }
            if (bytes.size() >= keep) {
                subscription.cancel();
                result.complete(bytes.toByteArray());
            }
        }

        @Override
        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            result.complete(bytes.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }
    }
}
