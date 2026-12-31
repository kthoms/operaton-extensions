/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import javax.net.ssl.SSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The authenticated HTTP calls of one Google account: the OAuth access token (obtained with the
 * service account's JWT assertion and cached until shortly before it expires), timeouts, the
 * bounded exponential backoff on retryable answers and error messages that never contain a key or
 * a token. Thread-safe: the {@link HttpClient} is, and the cached token is one immutable value in a
 * volatile field. Token requests are serialized so that concurrent calls share one; a call that waits
 * for the token request of another call waits no longer than the rest of its own {@code max-call-duration}
 * and then fails. No monitor is held across a network call.
 */
final class GoogleHttp {

    private static final Logger LOG = LoggerFactory.getLogger(GoogleHttp.class);
    private static final Duration TOKEN_SKEW = Duration.ofSeconds(60);
    private static final long MAX_JSON_BYTES = 32L * 1024 * 1024;
    private static final Set<Integer> TRANSIENT_SERVER_ERRORS = Set.of(500, 502, 503, 504);

    /** An HTTP answer: status, headers and the body bytes. */
    record Response(int status, HttpHeaders headers, byte[] body) {
        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /** The body parsed as a JSON object; fails loudly when it is not one. */
        Map<String, Object> json() {
            return Json.readObject(text());
        }
    }

    private final String name;
    private final GoogleAccountConfig config;
    private final ServiceAccountKey key;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient client;
    /** Serializes the token requests; taken with a wait bounded by the caller's {@code max-call-duration}. */
    private final ReentrantLock tokenLock = new ReentrantLock();
    /** The cached token and its expiry, replaced as one value; null when there is none. */
    private volatile AccessToken accessToken;

    /** An access token and when it expires; {@link #toString()} never shows the token. */
    private record AccessToken(String value, Instant expiry) {
        @Override
        public String toString() {
            return "AccessToken[value=***, expiry=" + expiry + "]";
        }
    }

    GoogleHttp(String name, GoogleAccountConfig config, ServiceAccountKey key, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.key = key;
        this.sleeper = sleeper;
        this.clock = clock;
        HttpClient.Builder builder =
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(config.getConnectTimeout());
        SSLContext tls = Tls.context(name, config);
        if (tls != null) {
            builder.sslContext(tls);
        }
        this.client = builder.build();
    }

    /** A JSON call with an optional JSON body; any non-2xx answer throws {@link GoogleApiException}. */
    Response json(String method, URI uri, String jsonBody, boolean idempotent) {
        byte[] body = jsonBody == null ? null : jsonBody.getBytes(StandardCharsets.UTF_8);
        return call(
                method,
                uri,
                Map.of("Accept", "application/json"),
                body,
                "application/json; charset=utf-8",
                idempotent,
                MAX_JSON_BYTES);
    }

    /**
     * An authenticated call; any non-2xx answer throws {@link GoogleApiException}.
     *
     * @param idempotent whether repeating the call after a server error cannot duplicate an effect
     * @param maxResponseBytes the largest answer that is read; a larger one fails the call
     */
    Response call(
            String method,
            URI uri,
            Map<String, String> headers,
            byte[] body,
            String contentType,
            boolean idempotent,
            long maxResponseBytes) {
        CallBudget budget = new CallBudget(config.getMaxCallDuration(), config.getRequestTimeout());
        int retries = 0;
        boolean tokenRefreshed = false;
        while (true) {
            AccessToken token = accessToken(budget);
            HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                    .timeout(config.getRequestTimeout())
                    .header("Authorization", "Bearer " + token.value());
            headers.forEach(request::header);
            if (body != null) {
                request.header("Content-Type", contentType);
                request.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
            } else {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            }
            requireRoom(budget, describe(method, uri));
            Response response = exchange(request.build(), maxResponseBytes, describe(method, uri));
            if (response.status() >= 200 && response.status() <= 299) {
                return response;
            }
            if (response.status() == 401 && !tokenRefreshed) {
                tokenRefreshed = true;
                invalidateToken(token);
                continue;
            }
            GoogleApiException failure = failure(describe(method, uri), response);
            boolean retryable = failure.isRateLimit()
                    || (TRANSIENT_SERVER_ERRORS.contains(response.status())
                            && (idempotent || config.isRetryUnsafeOperations()));
            if (!retryable) {
                throw failure;
            }
            Duration requested = retryAfter(response.headers(), clock);
            Duration wait = requested != null ? requested : backoff(retries);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (the service asks to wait " + wait + ", more than max-retry-wait "
                                + config.getMaxRetryWait() + ")");
            }
            if (retries >= config.getMaxRetries()) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (still failing after " + retries + " "
                                + (retries == 1 ? "retry" : "retries") + ")");
            }
            if (budget.cannotAfford(wait)) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (not retrying: another attempt after " + wait
                                + " could pass max-call-duration " + budget.max() + ")");
            }
            retries++;
            LOG.warn(
                    "{} answered HTTP {}; retry {}/{} after {}",
                    describe(method, uri),
                    response.status(),
                    retries,
                    config.getMaxRetries(),
                    wait);
            budget.slept(wait);
            pause(wait, describe(method, uri));
        }
    }

    /** Fails a request that would start after the {@code max-call-duration} of its call is used up. */
    private static void requireRoom(CallBudget budget, String what) {
        if (!budget.mayStartRequest()) {
            throw new GoogleWorkspaceException("Cannot call " + what + ": the max-call-duration " + budget.max()
                    + " of the call is used up by earlier requests of the same call");
        }
    }

    /** The bounded exponential backoff: {@code retry-delay * 2^retry}, plus up to 25 % jitter, at most {@code max-retry-wait}. */
    Duration backoff(int retry) {
        long baseMillis = config.getRetryDelay().toMillis();
        long shifted = retry >= 30 ? Long.MAX_VALUE : baseMillis << retry;
        long exponential = shifted < baseMillis ? Long.MAX_VALUE : shifted;
        long capped = Math.min(exponential, config.getMaxRetryWait().toMillis());
        long jitter = ThreadLocalRandom.current().nextLong(capped / 4 + 1);
        return Duration.ofMillis(
                Math.min(capped + jitter, config.getMaxRetryWait().toMillis()));
    }

    private void pause(Duration wait, String what) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GoogleWorkspaceException("Interrupted while waiting to retry " + what, e);
        }
    }

    /** The body cap of an answer: the caller's cap for a success, the JSON cap for an error answer. */
    private static long limitFor(int status, long maxResponseBytes) {
        return status >= 200 && status <= 299 ? maxResponseBytes : MAX_JSON_BYTES;
    }

    private Response exchange(HttpRequest request, long maxResponseBytes, String what) {
        try {
            HttpResponse<byte[]> response = sendWithin(client, request, info -> {
                long limit = limitFor(info.statusCode(), maxResponseBytes);
                long announced =
                        info.headers().firstValueAsLong("Content-Length").orElse(-1);
                // an announced size above the limit is refused below without reading the body
                return new CappedBody(announced > limit ? 1 : (int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
            });
            long declared =
                    response.headers().firstValueAsLong("Content-Length").orElse(-1);
            int status = response.statusCode();
            long limit = limitFor(status, maxResponseBytes);
            if (declared > limit) {
                throw new GoogleWorkspaceException(
                        what + " answers with " + declared + " bytes, more than the allowed " + limit);
            }
            byte[] body = response.body();
            if (body.length > limit) {
                throw new GoogleWorkspaceException(what + " answers with more than the allowed " + limit + " bytes");
            }
            return new Response(status, response.headers(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GoogleWorkspaceException("Interrupted while calling " + what, e);
        } catch (IOException e) {
            throw new GoogleWorkspaceException(
                    "Cannot call " + what + ": " + e.getClass().getSimpleName()
                            + " (check the network, the base URLs and the timeouts)",
                    e);
        }
    }

    /**
     * The exception for an error answer. Its message names the call, the status and Google's
     * machine-readable reason and status only: Google's message text can quote ids, ranges and
     * cell values, and exception messages end up in the engine database (incident messages).
     */
    private GoogleApiException failure(String what, Response response) {
        String reason = null;
        String googleStatus = null;
        try {
            Object error = Json.readObject(response.text()).get("error");
            if (error instanceof Map<?, ?> map) {
                googleStatus = map.get("status") instanceof String s ? token(s) : null;
                if (map.get("errors") instanceof java.util.List<?> list
                        && !list.isEmpty()
                        && list.get(0) instanceof Map<?, ?> first
                        && first.get("reason") instanceof String r) {
                    reason = token(r);
                }
            }
        } catch (GoogleWorkspaceException notJson) {
            // an answer that is not a Google error document: the status alone is reported
        }
        return new GoogleApiException(
                what + " failed with HTTP " + response.status()
                        + (reason != null
                                ? " (" + reason + ")"
                                : googleStatus != null ? " (" + googleStatus + ")" : ""),
                response.status(),
                reason,
                googleStatus);
    }

    /** Keeps only a short machine token (letters, digits, '_' '.' '-'); anything else is not echoed. */
    private static String token(String value) {
        return value.matches("[A-Za-z0-9_.-]{1,64}") ? value : null;
    }

    private static GoogleApiException withMessage(GoogleApiException original, String message) {
        GoogleApiException copy =
                new GoogleApiException(message, original.getStatus(), original.getReason(), original.getGoogleStatus());
        copy.initCause(original);
        return copy;
    }

    // --- OAuth access token -------------------------------------------------------------------

    private AccessToken accessToken(CallBudget budget) {
        AccessToken current = valid();
        if (current != null) {
            return current;
        }
        acquireTokenLock(budget);
        try {
            current = valid(); // another call may have requested it while this one waited
            return current != null ? current : fetchToken(budget);
        } finally {
            tokenLock.unlock();
        }
    }

    /** The cached token while it is not about to expire; else null. */
    private AccessToken valid() {
        AccessToken current = accessToken;
        return current != null && clock.instant().isBefore(current.expiry().minus(TOKEN_SKEW)) ? current : null;
    }

    /** Waits for {@link #tokenLock} for at most the rest of {@code budget}; never past it. */
    private void acquireTokenLock(CallBudget budget) {
        long left = budget.max().minus(budget.elapsed()).toNanos();
        try {
            if (!tokenLock.tryLock(Math.max(left, 0L), TimeUnit.NANOSECONDS)) {
                throw new GoogleWorkspaceException("Google account '" + name
                        + "': waiting for the token request of another call would exceed max-call-duration "
                        + budget.max() + "; the job fails and the engine's retry cycle takes over");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GoogleWorkspaceException(
                    "Interrupted while waiting for the token request of Google account '" + name + "'", e);
        }
    }

    /** Drops {@code rejected} (a token Google answered 401 to), unless another call already replaced it. */
    private synchronized void invalidateToken(AccessToken rejected) {
        if (accessToken == rejected) {
            accessToken = null;
        }
    }

    /**
     * Exchanges a signed JWT for an access token (RFC 7523 grant). Called with {@link #tokenLock} held and never
     * under a monitor, so {@link #invalidateToken(AccessToken)} does not wait for the network.
     */
    private AccessToken fetchToken(CallBudget budget) {
        long now = clock.instant().getEpochSecond();
        String assertion = key.assertion(config.getScopes(), config.getSubject(), now);
        String form =
                "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                        + "&assertion=" + URLEncoder.encode(assertion, StandardCharsets.UTF_8);
        URI uri = URI.create(key.tokenUri());
        String what = "the Google token endpoint for account '" + name + "'";
        int retries = 0;
        while (true) {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(config.getRequestTimeout())
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                    .build();
            requireRoom(budget, what);
            Response response = exchange(request, MAX_JSON_BYTES, what);
            int status = response.status();
            if (status >= 200 && status <= 299) {
                Map<String, Object> token = response.json();
                if (!(token.get("access_token") instanceof String value) || value.isBlank()) {
                    throw new GoogleWorkspaceException(what + " answered without an access_token");
                }
                if (!(token.get("expires_in") instanceof Number n) || n.longValue() <= 0) {
                    throw new GoogleWorkspaceException(what + " answered without a positive expires_in");
                }
                long expiresIn = n.longValue();
                AccessToken fetched = new AccessToken(value, clock.instant().plusSeconds(expiresIn));
                synchronized (this) {
                    accessToken = fetched;
                }
                return fetched;
            }
            boolean retryable = status == 429 || TRANSIENT_SERVER_ERRORS.contains(status);
            if (!retryable || retries >= config.getMaxRetries()) {
                throw new GoogleWorkspaceException(
                        "Cannot obtain an access token from " + what + ": HTTP " + status + " " + tokenError(response));
            }
            Duration requested = retryAfter(response.headers(), clock);
            Duration wait = requested != null ? requested : backoff(retries);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw new GoogleWorkspaceException("Cannot obtain an access token from " + what + ": HTTP " + status
                        + ", the service asks to wait " + wait + ", more than max-retry-wait "
                        + config.getMaxRetryWait());
            }
            if (budget.cannotAfford(wait)) {
                throw new GoogleWorkspaceException("Cannot obtain an access token from " + what + ": HTTP " + status
                        + ", not retrying: another attempt after " + wait + " could pass max-call-duration "
                        + budget.max());
            }
            retries++;
            LOG.warn("{} answered HTTP {}; retry {}/{} after {}", what, status, retries, config.getMaxRetries(), wait);
            budget.slept(wait);
            pause(wait, what);
        }
    }

    private String tokenError(Response response) {
        try {
            Map<String, Object> error = response.json();
            Object code = error.get("error");
            return code instanceof String text ? token(text) : "";
        } catch (GoogleWorkspaceException notJson) {
            return "";
        }
    }

    // --- helpers ------------------------------------------------------------------------------

    /** The wait the service asked for with {@code Retry-After}, or {@code null}. */
    static Duration retryAfter(HttpHeaders headers, Clock clock) {
        return headers.firstValue("Retry-After").map(v -> parseWait(v, clock)).orElse(null);
    }

    private static Duration parseWait(String value, Clock clock) {
        String text = value.trim();
        try {
            long millis = (long) Math.ceil(Double.parseDouble(text) * 1000);
            return millis < 0 ? Duration.ZERO : Duration.ofMillis(millis);
        } catch (NumberFormatException notSeconds) {
            try {
                Duration until = Duration.between(
                        ZonedDateTime.now(clock), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
                return until.isNegative() ? Duration.ZERO : until;
            } catch (DateTimeParseException notDate) {
                LOG.warn("Ignoring the unparseable Retry-After value");
                return null;
            }
        }
    }

    /** A short description of a call without query: method and path only. */
    private String describe(String method, URI uri) {
        String path = uri.getRawPath();
        int values = path.indexOf("/values/");
        if (values >= 0) {
            path = path.substring(0, values + "/values".length()) + "/...";
        }
        return "Google API call " + method + " " + path + " (account '" + name + "')";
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
