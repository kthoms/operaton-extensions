/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import javax.net.ssl.SSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The authenticated HTTP calls of one Google account: the OAuth access token (obtained with the
 * service account's JWT assertion and cached until shortly before it expires), timeouts, the
 * bounded exponential backoff on retryable answers and error messages that never contain a key or
 * a token. Thread-safe: the {@link HttpClient} is, and the token cache is guarded by a lock.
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
    private final Object tokenLock = new Object();
    private volatile String accessToken;
    private volatile Instant accessTokenExpiry = Instant.EPOCH;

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
        int retries = 0;
        boolean tokenRefreshed = false;
        while (true) {
            HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                    .timeout(config.getRequestTimeout())
                    .header("Authorization", "Bearer " + accessToken());
            headers.forEach(request::header);
            if (body != null) {
                request.header("Content-Type", contentType);
                request.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
            } else {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            }
            Response response = exchange(request.build(), maxResponseBytes, describe(method, uri));
            if (response.status() >= 200 && response.status() <= 299) {
                return response;
            }
            if (response.status() == 401 && !tokenRefreshed) {
                tokenRefreshed = true;
                invalidateToken();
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
            retries++;
            LOG.warn(
                    "{} answered HTTP {}; retry {}/{} after {}",
                    describe(method, uri),
                    response.status(),
                    retries,
                    config.getMaxRetries(),
                    wait);
            pause(wait, describe(method, uri));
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

    private Response exchange(HttpRequest request, long maxResponseBytes, String what) {
        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                long declared =
                        response.headers().firstValueAsLong("Content-Length").orElse(-1);
                int status = response.statusCode();
                boolean success = status >= 200 && status <= 299;
                long limit = success ? maxResponseBytes : MAX_JSON_BYTES;
                if (declared > limit) {
                    throw new GoogleWorkspaceException(
                            what + " answers with " + declared + " bytes, more than the allowed " + limit);
                }
                byte[] body = in.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
                if (body.length > limit) {
                    throw new GoogleWorkspaceException(
                            what + " answers with more than the allowed " + limit + " bytes");
                }
                return new Response(status, response.headers(), body);
            }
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

    private String accessToken() {
        String token = accessToken;
        if (token != null && clock.instant().isBefore(accessTokenExpiry.minus(TOKEN_SKEW))) {
            return token;
        }
        synchronized (tokenLock) {
            if (accessToken != null && clock.instant().isBefore(accessTokenExpiry.minus(TOKEN_SKEW))) {
                return accessToken;
            }
            fetchToken();
            return accessToken;
        }
    }

    private void invalidateToken() {
        synchronized (tokenLock) {
            accessToken = null;
            accessTokenExpiry = Instant.EPOCH;
        }
    }

    /** Exchanges a signed JWT for an access token (RFC 7523 grant); called under {@link #tokenLock}. */
    private void fetchToken() {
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
                accessToken = value;
                accessTokenExpiry = clock.instant().plusSeconds(expiresIn);
                return;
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
            retries++;
            LOG.warn("{} answered HTTP {}; retry {}/{} after {}", what, status, retries, config.getMaxRetries(), wait);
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
}
