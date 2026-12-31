/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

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
import java.util.ArrayList;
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
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The authenticated HTTP calls of one Salesforce org: the OAuth access token (client credentials or
 * JWT bearer grant, cached for {@code token-max-age} and requested anew once after an HTTP 401),
 * the instance URL from the token answer, timeouts that cover the whole exchange, the bounded
 * exponential backoff on retryable answers, and error messages that never contain a secret, a
 * token or record data. Thread-safe: the {@link HttpClient} is, and the cached token is one immutable
 * value in a volatile field. Token requests are serialized so that concurrent calls share one; a call
 * that waits for the token request of another call waits no longer than its own deadline
 * ({@code max-call-duration}) and then fails. No monitor is held across a network call.
 */
final class SalesforceHttp {

    private static final Logger LOG = LoggerFactory.getLogger(SalesforceHttp.class);
    private static final long MAX_JSON_BYTES = 32L * 1024 * 1024;
    private static final Set<Integer> TRANSIENT_SERVER_ERRORS = Set.of(502, 503, 504);
    private static final String TOKEN_PATH = "/services/oauth2/token";
    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1,40}");
    private static final Duration MAX_WAIT = Duration.ofSeconds(Long.MAX_VALUE);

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

    /** A cached access token and the instance URL it belongs to. */
    record Session(String accessToken, String instanceUrl, Instant expiry) {
        /** Masks the access token: a record's default text would print it. */
        @Override
        public String toString() {
            return "Session[accessToken=***, instanceUrl=" + instanceUrl + ", expiry=" + expiry + "]";
        }
    }

    private final String org;
    private final SalesforceOrgConfig config;
    private final JwtSigner signer;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient client;
    /** Serializes the token requests; taken with a wait bounded by the caller's deadline. */
    private final ReentrantLock tokenLock = new ReentrantLock();
    /** Guards the short changes of {@link #session}; never held across a network call. */
    private final Object stateLock = new Object();

    private volatile Session session;
    /** Bumped by {@link #forgetToken()}; guarded by {@link #stateLock}. */
    private int generation;

    SalesforceHttp(String org, SalesforceOrgConfig config, JwtSigner signer, Sleeper sleeper, Clock clock) {
        this.org = org;
        this.config = config;
        this.signer = signer;
        this.sleeper = sleeper;
        this.clock = clock;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** {@code /services/data/v<api-version>}: the prefix of every REST resource. */
    String dataPath() {
        return "/services/data/v" + config.getApiVersion();
    }

    /**
     * An authenticated JSON call on the instance; any answer outside 2xx throws {@link
     * SalesforceApiException}.
     *
     * @param method the HTTP method
     * @param pathAndQuery the already encoded path (starting with {@code /services/data/}) and query
     * @param label what the call does, for messages and logs; must not contain record data
     * @param jsonBody the request body or {@code null}
     * @param idempotent whether repeating the call after a server error cannot duplicate an effect
     * @param deadline when the whole operation must be done ({@code max-call-duration} after it
     *     started); no attempt or wait reaches past it
     */
    Response call(
            String method, String pathAndQuery, String label, String jsonBody, boolean idempotent, Instant deadline) {
        if (!pathAndQuery.startsWith("/services/data/")) {
            throw new SalesforceException(label + ": refusing a path outside /services/data/");
        }
        byte[] body = jsonBody == null ? null : jsonBody.getBytes(StandardCharsets.UTF_8);
        String what = "Salesforce " + label + " (org '" + org + "')";
        int retries = 0;
        boolean tokenRefreshed = false;
        while (true) {
            Session current = session(deadline);
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(current.instanceUrl() + pathAndQuery))
                    .timeout(attemptTimeout(what, deadline))
                    .header("Authorization", "Bearer " + current.accessToken())
                    .header("Accept", "application/json");
            if (body != null) {
                request.header("Content-Type", "application/json; charset=UTF-8");
                request.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
            } else {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            }
            Response response = exchange(request.build(), what);
            int status = response.status();
            if (status >= 200 && status <= 299) {
                return response;
            }
            if (status == 401 && !tokenRefreshed) {
                tokenRefreshed = true;
                LOG.debug("{} answered HTTP 401; requesting a new access token once", what);
                invalidate(current);
                continue;
            }
            SalesforceApiException failure = failure(what, response);
            boolean retryable = status == 429
                    || (TRANSIENT_SERVER_ERRORS.contains(status) && (idempotent || config.isRetryUnsafeOperations()));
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
            retries++;
            LOG.warn("{} answered HTTP {}; retry {}/{} after {}", what, status, retries, config.getMaxRetries(), wait);
            pauseWithin(wait, what, deadline);
        }
    }

    /**
     * The timeout of the next attempt: {@code request-timeout}, shortened to what is left of the
     * operation's {@code max-call-duration}; fails when nothing is left.
     */
    private Duration attemptTimeout(String what, Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.compareTo(Duration.ofMillis(1)) < 0) {
            throw new SalesforceException(what + ": the operation would take longer than max-call-duration "
                    + config.getMaxCallDuration() + " (it runs inside the engine transaction and must end before the"
                    + " job lock expires); lower maxRecords or raise max-call-duration below the job lock time");
        }
        return left.compareTo(config.getRequestTimeout()) < 0 ? left : config.getRequestTimeout();
    }

    /** Waits before a retry unless the wait would reach past the deadline, which fails the call instead. */
    private void pauseWithin(Duration wait, String what, Instant deadline) {
        if (clock.instant().plus(wait).isAfter(deadline)) {
            throw new SalesforceException(what + ": waiting " + wait + " to retry would exceed max-call-duration "
                    + config.getMaxCallDuration() + " (it runs inside the engine transaction and must end before the"
                    + " job lock expires)");
        }
        pause(wait, what);
    }

    /** The bounded exponential backoff: {@code retry-delay * 2^retry}, plus up to 25 % jitter, at most {@code max-retry-wait}. */
    Duration backoff(int retry) {
        long baseMillis = config.getRetryDelay().toMillis();
        long maxMillis = config.getMaxRetryWait().toMillis();
        // baseMillis << retry overflows exactly when baseMillis > Long.MAX_VALUE >> retry
        long exponential = retry >= 63 || baseMillis > (Long.MAX_VALUE >> retry) ? Long.MAX_VALUE : baseMillis << retry;
        long capped = Math.min(exponential, maxMillis);
        long jitter = ThreadLocalRandom.current().nextLong(capped / 4 + 1);
        long total = capped > Long.MAX_VALUE - jitter ? Long.MAX_VALUE : capped + jitter;
        return Duration.ofMillis(Math.min(total, maxMillis));
    }

    private void pause(Duration wait, String what) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SalesforceException("Interrupted while waiting to retry " + what, e);
        }
    }

    private Response exchange(HttpRequest request, String what) {
        try {
            HttpResponse<byte[]> response = sendWithin(client, request, info -> {
                long announced =
                        info.headers().firstValueAsLong("Content-Length").orElse(-1);
                // an announced size above the limit is refused below without reading the body
                return new CappedBody(announced > MAX_JSON_BYTES ? 1 : (int) (MAX_JSON_BYTES + 1));
            });
            long declared =
                    response.headers().firstValueAsLong("Content-Length").orElse(-1);
            if (declared > MAX_JSON_BYTES) {
                throw new SalesforceException(
                        what + " answers with " + declared + " bytes, more than the allowed " + MAX_JSON_BYTES);
            }
            byte[] body = response.body();
            if (body.length > MAX_JSON_BYTES) {
                throw new SalesforceException(
                        what + " answers with more than the allowed " + MAX_JSON_BYTES + " bytes");
            }
            return new Response(response.statusCode(), response.headers(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SalesforceException("Interrupted while calling " + what, e);
        } catch (IOException e) {
            if (e instanceof HttpTimeoutException
                    && request.timeout()
                            .filter(t -> t.compareTo(config.getRequestTimeout()) < 0)
                            .isPresent()) {
                // the attempt timeout was shortened to what was left of max-call-duration
                throw new SalesforceException(
                        what + ": the operation ran into max-call-duration " + config.getMaxCallDuration()
                                + " while waiting for the answer (it runs inside the engine transaction and must end"
                                + " before the job lock expires); lower maxRecords or raise max-call-duration below"
                                + " the job lock time",
                        e);
            }
            throw new SalesforceException(
                    "Cannot call " + what + ": " + e.getClass().getSimpleName()
                            + " (check the network, login-url, instance URL and the timeouts)",
                    e);
        }
    }

    /**
     * The exception for an error answer. Its message names the call, the status, the Salesforce
     * error codes and the field names only; the error texts stay in {@link SalesforceError#message()}.
     */
    private static SalesforceApiException failure(String what, Response response) {
        List<SalesforceError> errors = parseErrors(response);
        StringBuilder message =
                new StringBuilder(what).append(" failed with HTTP ").append(response.status());
        if (response.status() == 300) {
            message.append(" (")
                    .append(SalesforceApiException.MULTIPLE_CHOICES)
                    .append(": the external id matches more than one record)");
        } else if (!errors.isEmpty()) {
            message.append(" (");
            for (int i = 0; i < errors.size() && i < 5; i++) {
                SalesforceError error = errors.get(i);
                if (i > 0) {
                    message.append("; ");
                }
                message.append(error.errorCode() == null ? "UNKNOWN" : error.errorCode());
                if (!error.fields().isEmpty()) {
                    message.append(" on ").append(error.fields());
                }
            }
            if (errors.size() > 5) {
                message.append("; ").append(errors.size() - 5).append(" more");
            }
            message.append(')');
        }
        return new SalesforceApiException(message.toString(), response.status(), errors);
    }

    /** The error array of an answer, empty when the body is not one; codes and fields are kept only when they are tokens. */
    static List<SalesforceError> parseErrors(Response response) {
        Object document;
        try {
            document = Json.read(response.text());
        } catch (SalesforceException notJson) {
            LOG.debug("The error answer (HTTP {}) is not JSON", response.status());
            return List.of();
        }
        return errorsOf(document);
    }

    /** The errors of a parsed error array (a single object is accepted too); anything else gives none. */
    static List<SalesforceError> errorsOf(Object document) {
        List<?> entries =
                document instanceof List<?> list ? list : document instanceof Map<?, ?> map ? List.of(map) : List.of();
        List<SalesforceError> errors = new ArrayList<>();
        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> error)) {
                continue;
            }
            String code = error.get("errorCode") instanceof String text ? token(text) : null;
            String text = error.get("message") instanceof String m ? m : null;
            List<String> fields = new ArrayList<>();
            if (error.get("fields") instanceof List<?> names) {
                for (Object name : names) {
                    if (name instanceof String field && token(field) != null) {
                        fields.add(field);
                    }
                }
            }
            if (code != null || text != null) {
                errors.add(new SalesforceError(code, text, fields));
            }
        }
        return errors;
    }

    /** Keeps only a short machine token (letters, digits, '_' '.' '-'); anything else is not echoed. */
    static String token(String value) {
        return value.matches("[A-Za-z0-9_.-]{1,80}") ? value : null;
    }

    private static SalesforceApiException withMessage(SalesforceApiException original, String message) {
        SalesforceApiException copy = new SalesforceApiException(message, original.getStatus(), original.getErrors());
        copy.initCause(original);
        return copy;
    }

    // --- OAuth access token -------------------------------------------------------------------

    private Session session(Instant deadline) {
        Session current = valid();
        if (current != null) {
            return current;
        }
        acquireTokenLock(deadline);
        try {
            current = valid(); // another call may have requested it while this one waited
            if (current != null) {
                return current;
            }
            int generationBefore;
            synchronized (stateLock) {
                generationBefore = generation;
            }
            Session fetched = fetchToken(deadline);
            synchronized (stateLock) {
                if (generation == generationBefore) { // a forgetToken() during the request wins over its result
                    session = fetched;
                }
            }
            return fetched;
        } finally {
            tokenLock.unlock();
        }
    }

    /** The cached session while it has not expired; else null. */
    private Session valid() {
        Session current = session;
        return current != null && clock.instant().isBefore(current.expiry()) ? current : null;
    }

    /** Waits for {@link #tokenLock} for at most the time left until {@code deadline}; never past it. */
    private void acquireTokenLock(Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        try {
            if (!tokenLock.tryLock(Math.max(left.toNanos(), 0L), TimeUnit.NANOSECONDS)) {
                throw new SalesforceException("Salesforce org '" + org
                        + "': waiting for the token request of another call would exceed max-call-duration "
                        + config.getMaxCallDuration() + "; the job fails and the engine's retry cycle takes over");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SalesforceException(
                    "Interrupted while waiting for the token request of Salesforce org '" + org + "'", e);
        }
    }

    /**
     * Drops the cached access token, so the next call requests a new one. It never waits for a token request
     * in flight: that request still serves its own call, but its result is not cached.
     */
    void forgetToken() {
        synchronized (stateLock) {
            generation++;
            session = null;
        }
    }

    /** Drops the session that answered 401, unless another thread already replaced it. */
    private void invalidate(Session used) {
        synchronized (stateLock) {
            if (session == used) {
                session = null;
            }
        }
    }

    /** Requests a token; called with {@link #tokenLock} held and never under a monitor. */
    private Session fetchToken(Instant deadline) {
        URI uri = URI.create(config.getLoginUrl() + TOKEN_PATH);
        String what = "the Salesforce token endpoint of org '" + org + "'";
        int retries = 0;
        while (true) {
            // a JWT assertion lives two minutes: sign a fresh one for every attempt, never re-send one
            String form = tokenForm();
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(attemptTimeout(what, deadline))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                    .build();
            Response response = exchange(request, what);
            int status = response.status();
            if (status >= 200 && status <= 299) {
                return session(what, response);
            }
            boolean retryable = status == 429 || TRANSIENT_SERVER_ERRORS.contains(status);
            if (!retryable || retries >= config.getMaxRetries()) {
                throw new SalesforceException("Cannot obtain an access token from " + what + " (" + config.getAuthFlow()
                        + "): HTTP " + status + tokenError(response));
            }
            Duration requested = retryAfter(response.headers(), clock);
            Duration wait = requested != null ? requested : backoff(retries);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw new SalesforceException("Cannot obtain an access token from " + what + ": HTTP " + status
                        + ", the service asks to wait " + wait + ", more than max-retry-wait "
                        + config.getMaxRetryWait());
            }
            retries++;
            LOG.warn("{} answered HTTP {}; retry {}/{} after {}", what, status, retries, config.getMaxRetries(), wait);
            pauseWithin(wait, what, deadline);
        }
    }

    /** The form of one token request; for the JWT bearer flow with an assertion signed now. */
    private String tokenForm() {
        if (config.isJwtBearer()) {
            return "grant_type=" + encode("urn:ietf:params:oauth:grant-type:jwt-bearer") + "&assertion="
                    + encode(signer.assertion(clock.instant().getEpochSecond()));
        }
        return "grant_type=client_credentials&client_id=" + encode(config.getClientId()) + "&client_secret="
                + encode(config.getClientSecret());
    }

    private Session session(String what, Response response) {
        Map<String, Object> token;
        try {
            token = response.json();
        } catch (SalesforceException e) {
            throw new SalesforceException(what + " answered with a body that is not a JSON object");
        }
        if (!(token.get("access_token") instanceof String accessToken) || accessToken.isBlank()) {
            throw new SalesforceException(what + " answered without an access_token");
        }
        String instanceUrl = config.getInstanceUrl();
        if (instanceUrl == null) {
            if (!(token.get("instance_url") instanceof String answered) || answered.isBlank()) {
                throw new SalesforceException(
                        what + " answered without an instance_url; set instance-url in the configuration");
            }
            instanceUrl = answered.endsWith("/") ? answered.substring(0, answered.length() - 1) : answered;
            SalesforceOrgConfig.checkSecureUrl(what + ": the answered ", "instance_url", instanceUrl);
        }
        return new Session(accessToken, instanceUrl, clock.instant().plus(config.getTokenMaxAge()));
    }

    /** The OAuth {@code error} code of a token answer ({@code invalid_grant}, ...), never its description. */
    private static String tokenError(Response response) {
        try {
            Object error = response.json().get("error");
            String code = error instanceof String text ? token(text) : null;
            return code == null ? "" : " (" + code + ")";
        } catch (SalesforceException notJson) {
            LOG.debug("The token error answer is not JSON");
            return "";
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    // --- helpers ------------------------------------------------------------------------------

    /** The wait the service asked for with {@code Retry-After}, or {@code null}. */
    static Duration retryAfter(HttpHeaders headers, Clock clock) {
        return headers.firstValue("Retry-After").map(v -> parseWait(v, clock)).orElse(null);
    }

    /**
     * {@code Retry-After} is {@code delay-seconds} (digits only) or an HTTP-date (RFC 9110 section
     * 10.2.3). A date in the past means no wait; a number too large for a {@code long} the longest
     * wait, which then exceeds {@code max-retry-wait}; anything else is ignored with a warning and the
     * backoff applies.
     */
    private static Duration parseWait(String value, Clock clock) {
        String text = value.trim();
        if (DELAY_SECONDS.matcher(text).matches()) {
            return text.length() > 18 ? MAX_WAIT : Duration.ofSeconds(Long.parseLong(text));
        }
        try {
            Duration until = Duration.between(
                    ZonedDateTime.now(clock), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
            return until.isNegative() ? Duration.ZERO : until;
        } catch (DateTimeParseException notDate) {
            LOG.warn("Ignoring the unparseable Retry-After value");
            return null;
        }
    }

    /**
     * Sends {@code request} and waits for the complete answer, body included, for at most the
     * request's timeout. {@code HttpRequest.Builder.timeout} alone only bounds the wait for the
     * response headers, so a server that sends them and then stalls the body would block the
     * calling thread forever.
     */
    private static <T> HttpResponse<T> sendWithin(
            HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        Duration deadline = request.timeout()
                .orElseThrow(() -> new IllegalArgumentException("the request has no timeout to bound the exchange"));
        return awaitWithin(client.sendAsync(request, handler), deadline);
    }

    /**
     * Waits for {@code exchange} for at most {@code deadline}. An answer that arrived in full at the
     * moment the deadline passed is returned, never discarded: discarding it would make the caller
     * repeat a request the server has already carried out.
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
