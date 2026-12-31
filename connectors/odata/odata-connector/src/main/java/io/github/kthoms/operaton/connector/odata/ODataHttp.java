/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The authenticated HTTP calls of one OData service: the credentials (none, basic, bearer, or an
 * OAuth 2.0 client credentials token that is cached and requested anew once after an HTTP 401), the
 * optional CSRF token of SAP Gateway, timeouts that cover the whole exchange, the bounded retries
 * of HTTP 429 and (for calls that can be repeated) 502, 503 and 504, and error messages that never
 * contain a secret, a token or entity data. Redirects are never followed and a request never
 * leaves the origin of the service root, so credentials cannot be sent to another host.
 * Thread-safe: the {@link HttpClient} is, and each cached token is one volatile field. The OAuth
 * token requests and the CSRF token requests are each serialized so that concurrent calls share
 * one; a call that waits for the token request of another call waits no longer than its own
 * deadline ({@code max-call-duration}) and then fails. No monitor is held across a network call.
 */
final class ODataHttp {

    private static final Logger LOG = LoggerFactory.getLogger(ODataHttp.class);
    private static final int MAX_BODY_BYTES = 16 * 1024 * 1024;
    private static final Set<Integer> TRANSIENT_SERVER_ERRORS = Set.of(502, 503, 504);
    private static final Pattern SECONDS = Pattern.compile("[0-9]{1,9}(\\.[0-9]{1,6})?");
    /** Shorter than the lifetime the server grants, so a token is not used right at its expiry. */
    private static final Duration TOKEN_SAFETY_MARGIN = Duration.ofSeconds(60);
    /** The lifetime assumed for a token answer without {@code expires_in} (RFC 6749 section 5.1: RECOMMENDED only). */
    static final Duration DEFAULT_TOKEN_LIFETIME = Duration.ofMinutes(5);
    /** A longer {@code expires_in} is cut to this: the token is then requested anew once a day at the latest. */
    static final Duration MAX_TOKEN_LIFETIME = Duration.ofDays(1);

    /** An HTTP answer: status, headers and the body bytes. */
    record Response(int status, HttpHeaders headers, byte[] body) {
        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        boolean hasBody() {
            return body.length > 0 && !text().isBlank();
        }

        /** The body parsed as a JSON object; fails loudly when it is not one. */
        Map<String, Object> json() {
            return Json.readObject(text());
        }
    }

    record AccessToken(String value, Instant expiry) {
        /** Masks the secret: a record prints its components by default. */
        @Override
        public String toString() {
            return "AccessToken[value=***, expiry=" + expiry + "]";
        }
    }

    private final String name;
    private final ODataServiceConfig config;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient client;
    private final ExecutorService executor;
    private volatile boolean closed;
    private final URI root;
    private final String staticAuthorization;
    /** Serializes the OAuth token requests; taken with a wait bounded by the caller's deadline. */
    private final ReentrantLock tokenLock = new ReentrantLock();
    /** Serializes the CSRF token requests; taken with a wait bounded by the caller's deadline. */
    private final ReentrantLock csrfLock = new ReentrantLock();
    /** Guards the short changes of {@link #accessToken} and {@link #csrfToken}; never held across a network call. */
    private final Object stateLock = new Object();

    private volatile AccessToken accessToken;
    /** Counts {@link #forgetToken()} calls; read and changed under {@link #stateLock}. */
    private long forgetGeneration;

    private volatile String csrfToken;

    ODataHttp(String name, ODataServiceConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.sleeper = sleeper;
        this.clock = clock;
        this.root = URI.create(config.getServiceRoot());
        this.staticAuthorization = switch (config.getAuthentication()) {
            case ODataServiceConfig.AUTH_BASIC ->
                "Basic "
                        + Base64.getEncoder()
                                .encodeToString((config.getUsername() + ":" + config.getPassword())
                                        .getBytes(StandardCharsets.UTF_8));
            case ODataServiceConfig.AUTH_BEARER -> "Bearer " + config.getToken();
            default -> null;
        };
        // The client's own threads come from an executor that close() can shut down: HttpClient has no close
        // before JDK 21, and the build target is 17.
        AtomicInteger threads = new AtomicInteger();
        this.executor = Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "odata-" + name + "-http-" + threads.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        HttpClient.Builder builder = HttpClient.newBuilder()
                .executor(executor)
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout());
        if (config.isCsrfProtection()) {
            // the CSRF token of SAP Gateway belongs to the session the cookies carry
            builder.cookieHandler(new CookieManager());
        }
        this.client = builder.build();
    }

    /**
     * Releases the connections and threads of the client; later calls fail with an {@link ODataException}.
     * Calls in flight are cancelled. Idempotent.
     */
    void close() {
        if (closed) {
            return;
        }
        closed = true;
        // JDK 21 and later: HttpClient.shutdownNow() ends the selector thread and the connections at once
        // (this class is compiled for 17, so it is looked up; on 17 the client ends with its executor).
        try {
            HttpClient.class.getMethod("shutdownNow").invoke(client);
        } catch (NoSuchMethodException e) {
            // JDK 17 to 20: no such method; the executor below is what can be released
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new ODataException("OData service '" + name + "': closing the HTTP client failed", e);
        } finally {
            executor.shutdownNow();
        }
    }

    /** The service root without a trailing slash. */
    String root() {
        return config.getServiceRoot();
    }

    /** The configuration of the service. */
    ODataServiceConfig config() {
        return config;
    }

    /**
     * Whether {@code uri} has the origin (scheme, host and port) of the service root and carries no
     * user info.
     */
    boolean isSameOrigin(URI uri) {
        return uri.getScheme() != null
                && uri.getHost() != null
                && uri.getRawUserInfo() == null
                && uri.getScheme().equalsIgnoreCase(root.getScheme())
                && uri.getHost().equalsIgnoreCase(root.getHost())
                && port(uri) == port(root);
    }

    private static int port(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /**
     * An authenticated JSON call; any answer outside 2xx throws {@link ODataApiException}.
     *
     * @param method the HTTP method
     * @param uri the complete, encoded URL; must be on the origin of the service root
     * @param label what the call does, for messages and logs; must not contain entity data
     * @param jsonBody the request body, or {@code null}
     * @param extraHeaders the headers of this call ({@code If-Match}, {@code Prefer})
     * @param idempotent whether repeating the call after HTTP 502, 503 or 504 cannot duplicate an effect
     * @param deadlineNanos the {@link System#nanoTime()} at which the operation must be over
     */
    Response call(
            String method,
            URI uri,
            String label,
            String jsonBody,
            Map<String, String> extraHeaders,
            boolean idempotent,
            long deadlineNanos) {
        return call(method, uri, label, jsonBody, extraHeaders, idempotent, 0, deadlineNanos);
    }

    /**
     * Like {@link #call(String, URI, String, String, Map, boolean, long)}, and an answer with the
     * status {@code statusAfterServerError} (0 for none) is returned instead of failing when an
     * earlier attempt of this call was answered with HTTP 502, 503 or 504: the service may have
     * applied that attempt, so the repeat finding the effect already in place (a 404 for a delete)
     * is not a failure. The status of the first attempt is never accepted.
     */
    Response call(
            String method,
            URI uri,
            String label,
            String jsonBody,
            Map<String, String> extraHeaders,
            boolean idempotent,
            int statusAfterServerError,
            long deadlineNanos) {
        String what = "OData service '" + name + "': " + label;
        if (closed) {
            throw new ODataException(what + ": the service is closed");
        }
        if (!isSameOrigin(uri)) {
            throw new ODataException(what + ": refusing a URL outside the origin of the service root");
        }
        boolean modifying = !method.equals("GET");
        boolean authRefreshed = false;
        boolean csrfRefreshed = false;
        boolean serverErrorSeen = false;
        int retries = 0;
        while (true) {
            AccessToken usedToken = null;
            String usedCsrfToken = null;
            HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                    .header("Accept", "application/json")
                    .header("OData-Version", "4.0")
                    .header("OData-MaxVersion", "4.0");
            if (config.getAuthentication().equals(ODataServiceConfig.AUTH_OAUTH2)) {
                usedToken = token(deadlineNanos);
                request.header("Authorization", "Bearer " + usedToken.value());
            } else if (staticAuthorization != null) {
                request.header("Authorization", staticAuthorization);
            }
            config.getHeaders().forEach(request::header);
            extraHeaders.forEach(request::header);
            if (config.isCsrfProtection() && modifying) {
                usedCsrfToken = csrfToken(deadlineNanos);
                request.header("X-CSRF-Token", usedCsrfToken);
            }
            if (jsonBody != null) {
                request.header("Content-Type", "application/json; charset=utf-8")
                        .method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
            } else {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            }
            Response response = send(request.build(), what, deadlineNanos);
            int status = response.status();
            if (status >= 200 && status <= 299) {
                return response;
            }
            if (serverErrorSeen && statusAfterServerError != 0 && status == statusAfterServerError) {
                LOG.info("{} answered HTTP {} after an earlier HTTP 502, 503 or 504; taken as done", what, status);
                return response;
            }
            if (status == 401 && usedToken != null && !authRefreshed) {
                authRefreshed = true;
                LOG.debug("{} answered HTTP 401; requesting a new access token once", what);
                invalidate(usedToken);
                continue;
            }
            if (status == 403
                    && modifying
                    && config.isCsrfProtection()
                    && !csrfRefreshed
                    && "required"
                            .equalsIgnoreCase(response.headers()
                                    .firstValue("x-csrf-token")
                                    .orElse(""))) {
                csrfRefreshed = true;
                LOG.debug("{} answered HTTP 403 with a CSRF token request; fetching a new token once", what);
                synchronized (stateLock) {
                    // a token another call fetched in the meantime stays
                    if (usedCsrfToken != null && usedCsrfToken.equals(csrfToken)) {
                        csrfToken = null;
                    }
                }
                continue;
            }
            ODataApiException failure = failure(what, response);
            boolean retryable = status == 429 || (idempotent && TRANSIENT_SERVER_ERRORS.contains(status));
            if (!retryable) {
                throw failure;
            }
            Duration requested = retryAfter(response.headers());
            Duration wait = requested != null ? requested : backoff(retries);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (the service asks to wait " + wait + ", more than max-retry-wait "
                                + config.getMaxRetryWait() + ")",
                        requested);
            }
            if (retries >= config.getMaxRetries()) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (still failing after " + retries + " "
                                + (retries == 1 ? "retry" : "retries") + ")",
                        requested);
            }
            if (wait.toNanos() >= deadlineNanos - System.nanoTime()) {
                throw withMessage(
                        failure,
                        failure.getMessage() + " (waiting " + wait
                                + " to retry does not fit into the max-call-duration " + config.getMaxCallDuration()
                                + ")",
                        requested);
            }
            retries++;
            if (TRANSIENT_SERVER_ERRORS.contains(status)) {
                serverErrorSeen = true;
            }
            LOG.warn("{} answered HTTP {}; retry {}/{} after {}", what, status, retries, config.getMaxRetries(), wait);
            pause(wait, what);
        }
    }

    /** {@code retry-delay * 2^retry}, at most {@code max-retry-wait}. */
    Duration backoff(int retry) {
        long maxMillis = config.getMaxRetryWait().toMillis();
        long millis = config.getRetryDelay().toMillis();
        for (int i = 0; i < retry && millis < maxMillis; i++) {
            millis = Math.min(maxMillis, millis * 2);
        }
        return Duration.ofMillis(Math.min(millis, maxMillis));
    }

    private void pause(Duration wait, String what) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ODataException("Interrupted while waiting to retry " + what, e);
        }
    }

    // --- one exchange --------------------------------------------------------------------------

    /**
     * One exchange under a single deadline that covers connecting, the headers and the whole body
     * ({@link HttpRequest#timeout} alone stops at the headers): {@code request-timeout}, or what is
     * left of the operation's {@code max-call-duration} when that is less. On expiry the exchange is
     * cancelled.
     */
    private Response send(HttpRequest request, String what, long deadlineNanos) {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw new ODataException(what + " was not started: the max-call-duration " + config.getMaxCallDuration()
                    + " of the operation it belongs to has expired");
        }
        long requestNanos = config.getRequestTimeout().toNanos();
        boolean operationLimited = remaining < requestNanos;
        long limitNanos = Math.min(requestNanos, remaining);
        CompletableFuture<HttpResponse<byte[]>> exchange =
                client.sendAsync(request, responseInfo -> new LimitedBody(MAX_BODY_BYTES));
        try {
            HttpResponse<byte[]> response = exchange.get(limitNanos, TimeUnit.NANOSECONDS);
            return new Response(response.statusCode(), response.headers(), response.body());
        } catch (TimeoutException e) {
            exchange.cancel(true);
            if (operationLimited) {
                throw new ODataException(
                        what + " did not complete within the max-call-duration " + config.getMaxCallDuration()
                                + " of the operation it belongs to",
                        e);
            }
            throw new ODataException(
                    what + " did not complete within request-timeout " + config.getRequestTimeout()
                            + " (answer headers and body included)",
                    e);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new ODataException("Interrupted while calling " + what, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BodyTooLargeException) {
                throw new ODataException(
                        what + " answered with more than " + MAX_BODY_BYTES
                                + " bytes; narrow the request ($select, $top, maxResults)",
                        cause);
            }
            if (cause instanceof IOException) {
                throw new ODataException(
                        "Cannot call " + what + ": " + cause.getClass().getSimpleName()
                                + " (check the service root, the network and the timeouts)",
                        cause);
            }
            throw new ODataException(
                    "Calling " + what + " failed unexpectedly: "
                            + (cause == null ? e : cause).getClass().getSimpleName(),
                    cause == null ? e : cause);
        }
    }

    // --- errors --------------------------------------------------------------------------------

    /**
     * The exception for an error answer. Its message names the call, the status and the OData error
     * codes only; the texts of the service's error messages stay out (they can echo entity values).
     */
    private ODataApiException failure(String what, Response response) {
        List<String> codes = errorCodes(response);
        StringBuilder message =
                new StringBuilder(what).append(" failed with HTTP ").append(response.status());
        if (!codes.isEmpty()) {
            message.append(" (error code ")
                    .append(String.join(", ", codes.subList(0, Math.min(codes.size(), 4))))
                    .append(')');
        }
        return new ODataApiException(message.toString(), response.status(), codes, retryAfter(response.headers()));
    }

    /**
     * The codes in an OData error answer: {@code error.code}, then the codes of {@code
     * error.details}, each only when it is a short machine token.
     */
    static List<String> errorCodes(Response response) {
        List<String> codes = new ArrayList<>();
        if (!response.hasBody()) {
            return codes;
        }
        Map<String, Object> answer;
        try {
            answer = response.json();
        } catch (ODataException e) {
            // an error answer that is no JSON (a proxy's HTML page): the status code alone describes it
            LOG.debug("The error answer (HTTP {}) is not a JSON object", response.status());
            return codes;
        }
        if (!(answer.get("error") instanceof Map<?, ?> error)) {
            return codes;
        }
        if (error.get("code") instanceof String code && Names.token(code) != null) {
            codes.add(code);
        }
        if (error.get("details") instanceof List<?> details) {
            for (Object detail : details) {
                if (detail instanceof Map<?, ?> map
                        && map.get("code") instanceof String code
                        && Names.token(code) != null) {
                    codes.add(code);
                }
            }
        }
        return codes;
    }

    private static ODataApiException withMessage(ODataApiException original, String message, Duration requested) {
        ODataApiException copy =
                new ODataApiException(message, original.getHttpStatus(), original.getErrorCodes(), requested);
        copy.initCause(original);
        return copy;
    }

    /** The wait the service asked for ({@code Retry-After} in seconds or as HTTP date), or {@code null}. */
    Duration retryAfter(HttpHeaders headers) {
        Optional<String> value = headers.firstValue("Retry-After");
        if (value.isEmpty()) {
            return null;
        }
        String text = value.get().trim();
        if (SECONDS.matcher(text).matches()) {
            return Duration.ofMillis((long) Math.ceil(Double.parseDouble(text) * 1000));
        }
        try {
            Duration until = Duration.between(
                    ZonedDateTime.now(clock), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
            return until.isNegative() ? Duration.ZERO : until;
        } catch (DateTimeParseException notDate) {
            // neither seconds nor an HTTP date (NaN, 5d, garbage): the backoff applies
            LOG.warn("Ignoring the unparseable Retry-After value");
            return null;
        }
    }

    // --- OAuth 2.0 client credentials ---------------------------------------------------------

    private AccessToken token(long deadlineNanos) {
        AccessToken current = validToken();
        if (current != null) {
            return current;
        }
        acquire(tokenLock, deadlineNanos, "the token request");
        try {
            current = validToken(); // another call may have requested it while this one waited
            if (current != null) {
                return current;
            }
            long generation;
            synchronized (stateLock) {
                generation = forgetGeneration;
            }
            AccessToken fetched = fetchToken(deadlineNanos);
            synchronized (stateLock) {
                // a forgetToken() issued while the request was in flight wins: this call still uses the token it
                // fetched, but the next call requests a new one
                if (generation == forgetGeneration) {
                    accessToken = fetched;
                }
            }
            return fetched;
        } finally {
            tokenLock.unlock();
        }
    }

    /** The cached access token while it has not expired; else null. */
    private AccessToken validToken() {
        AccessToken current = accessToken;
        return current != null && clock.instant().isBefore(current.expiry()) ? current : null;
    }

    /**
     * Waits for {@code lock} for at most the time left until {@code deadlineNanos}; never past it.
     *
     * @param request what the lock serializes, for the message
     */
    private void acquire(ReentrantLock lock, long deadlineNanos, String request) {
        try {
            if (!lock.tryLock(Math.max(deadlineNanos - System.nanoTime(), 0L), TimeUnit.NANOSECONDS)) {
                throw new ODataException("OData service '" + name + "': waiting for " + request
                        + " of another call would exceed max-call-duration " + config.getMaxCallDuration()
                        + "; the job fails and the engine's retry cycle takes over");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ODataException(
                    "Interrupted while waiting for " + request + " of OData service '" + name + "'", e);
        }
    }

    /**
     * Drops the cached access token, so the next call requests a new one. Never waits for a token request in flight;
     * the call that made that request still uses its token, but the token is not cached.
     */
    void forgetToken() {
        synchronized (stateLock) {
            forgetGeneration++;
            accessToken = null;
        }
    }

    /** Drops the token that answered 401, unless another thread already replaced it. */
    private void invalidate(AccessToken used) {
        synchronized (stateLock) {
            if (accessToken == used) {
                accessToken = null;
            }
        }
    }

    /** Requests an access token; called with {@link #tokenLock} held and never under a monitor. */
    private AccessToken fetchToken(long deadlineNanos) {
        String what = "the token endpoint of OData service '" + name + "'";
        StringBuilder form = new StringBuilder("grant_type=client_credentials");
        if (config.getScope() != null) {
            form.append("&scope=").append(encode(config.getScope()));
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(config.getTokenUrl()))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json");
        if (ODataServiceConfig.CLIENT_AUTH_BASIC.equals(config.getTokenClientAuthentication())) {
            request.header(
                    "Authorization",
                    "Basic "
                            + Base64.getEncoder()
                                    .encodeToString(
                                            (encode(config.getClientId()) + ":" + encode(config.getClientSecret()))
                                                    .getBytes(StandardCharsets.UTF_8)));
        } else {
            form.append("&client_id=")
                    .append(encode(config.getClientId()))
                    .append("&client_secret=")
                    .append(encode(config.getClientSecret()));
        }
        HttpRequest built = request.POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8))
                .build();
        int retries = 0;
        while (true) {
            Response response = send(built, what, deadlineNanos);
            int status = response.status();
            if (status >= 200 && status <= 299) {
                return parseToken(what, response);
            }
            boolean retryable = status == 429 || TRANSIENT_SERVER_ERRORS.contains(status);
            if (!retryable || retries >= config.getMaxRetries()) {
                throw new ODataException(
                        "Cannot obtain an access token from " + what + ": HTTP " + status + tokenError(response));
            }
            Duration requested = retryAfter(response.headers());
            Duration wait = requested != null ? requested : backoff(retries);
            if (wait.compareTo(config.getMaxRetryWait()) > 0 || wait.toNanos() >= deadlineNanos - System.nanoTime()) {
                throw new ODataException("Cannot obtain an access token from " + what + ": HTTP " + status
                        + ", the service asks to wait " + wait + ", which exceeds max-retry-wait "
                        + config.getMaxRetryWait() + " or the max-call-duration");
            }
            retries++;
            LOG.warn("{} answered HTTP {}; retry {}/{} after {}", what, status, retries, config.getMaxRetries(), wait);
            pause(wait, what);
        }
    }

    private AccessToken parseToken(String what, Response response) {
        Map<String, Object> answer;
        try {
            answer = response.json();
        } catch (ODataException e) {
            throw new ODataException(what + " answered with a body that is not a JSON object");
        }
        if (!(answer.get("access_token") instanceof String value) || value.isBlank()) {
            throw new ODataException(what + " answered without an access_token");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                throw new ODataException(what + " answered with an access_token that is not a valid header value");
            }
        }
        Object lifetime = answer.get("expires_in");
        if (lifetime == null) {
            // RFC 6749 section 5.1 makes expires_in RECOMMENDED: assume a short life; a 401 renews it earlier
            return new AccessToken(value, clock.instant().plus(DEFAULT_TOKEN_LIFETIME));
        }
        long seconds;
        if (lifetime instanceof Number number) {
            seconds = number.longValue();
        } else if (lifetime instanceof String text && text.trim().matches("[0-9]{1,9}")) {
            seconds = Long.parseLong(text.trim());
        } else {
            throw new ODataException(what + " answered with an expires_in that is not a number of seconds");
        }
        Duration usable = Duration.ofSeconds(Math.min(seconds, MAX_TOKEN_LIFETIME.toSeconds()))
                .minus(TOKEN_SAFETY_MARGIN);
        if (usable.isNegative() || usable.isZero()) {
            // a token that lives less than the margin is used once: valid until now
            usable = Duration.ofSeconds(1);
        }
        return new AccessToken(value, clock.instant().plus(usable));
    }

    /** The OAuth {@code error} code of a token answer ({@code invalid_client}, ...), never its description. */
    private static String tokenError(Response response) {
        if (!response.hasBody()) {
            return "";
        }
        try {
            Object error = response.json().get("error");
            String code = error instanceof String text ? Names.token(text) : null;
            return code == null ? "" : " (" + code + ")";
        } catch (ODataException notJson) {
            LOG.debug("The token error answer is not JSON");
            return "";
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    // --- CSRF token (SAP Gateway) -------------------------------------------------------------

    private String csrfToken(long deadlineNanos) {
        String current = csrfToken;
        if (current != null) {
            return current;
        }
        acquire(csrfLock, deadlineNanos, "the CSRF token request");
        try {
            current = csrfToken; // another call may have fetched it while this one waited
            if (current != null) {
                return current;
            }
            String fetched = fetchCsrfToken(deadlineNanos);
            synchronized (stateLock) {
                csrfToken = fetched;
            }
            return fetched;
        } finally {
            csrfLock.unlock();
        }
    }

    /** Fetches a CSRF token; called with {@link #csrfLock} held and never under a monitor. */
    private String fetchCsrfToken(long deadlineNanos) {
        String what = "the CSRF token request of OData service '" + name + "'";
        HttpRequest.Builder request = HttpRequest.newBuilder(root)
                .header("Accept", "application/json")
                .header("OData-Version", "4.0")
                .header("OData-MaxVersion", "4.0")
                .header("X-CSRF-Token", "Fetch");
        if (config.getAuthentication().equals(ODataServiceConfig.AUTH_OAUTH2)) {
            request.header("Authorization", "Bearer " + token(deadlineNanos).value());
        } else if (staticAuthorization != null) {
            request.header("Authorization", staticAuthorization);
        }
        config.getHeaders().forEach(request::header);
        Response response = send(request.GET().build(), what, deadlineNanos);
        if (response.status() < 200 || response.status() > 299) {
            throw new ODataException("Cannot fetch a CSRF token: " + what + " answered HTTP " + response.status());
        }
        String token = response.headers().firstValue("x-csrf-token").orElse(null);
        if (token == null || token.isBlank() || token.equalsIgnoreCase("required")) {
            throw new ODataException("Cannot fetch a CSRF token: " + what + " answered without an x-csrf-token header;"
                    + " switch csrf-protection off for a service that does not use it");
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                throw new ODataException("Cannot fetch a CSRF token: " + what + " answered with an invalid token");
            }
        }
        return token;
    }

    /** Collects the body up to a limit and then fails instead of truncating. */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {

        private final int limit;
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream collected = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        LimitedBody(int limit) {
            this.limit = limit;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (collected.size() + buffer.remaining() > limit) {
                    subscription.cancel();
                    result.completeExceptionally(new BodyTooLargeException());
                    return;
                }
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                collected.write(bytes, 0, bytes.length);
            }
        }

        @Override
        public void onError(Throwable throwable) {
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            result.complete(collected.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }
    }

    private static final class BodyTooLargeException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BodyTooLargeException() {
            super("answer body too large", null, false, false);
        }
    }
}
