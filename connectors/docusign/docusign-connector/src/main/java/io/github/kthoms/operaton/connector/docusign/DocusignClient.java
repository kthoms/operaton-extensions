/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import io.github.kthoms.operaton.connector.docusign.internal.CallPasses;
import io.github.kthoms.operaton.connector.docusign.internal.DocusignHttp;
import io.github.kthoms.operaton.connector.docusign.internal.Json;
import io.github.kthoms.operaton.connector.docusign.internal.Rsa;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The DocuSign eSignature REST API v2.1 over the JDK HTTP client: JWT grant authentication with a thread-safe token
 * cache, and the four operations of the connector. Every request has a connect timeout and an attempt deadline
 * ({@code request-timeout}, headers and body), and the whole connector call, every request of it (the OAuth ones, a
 * repeat after a 401) and the waits between attempts, is bounded by {@code max-call-duration}; the host of the
 * account's {@code base_uri} must be on the allow-list; a timeout, 429 or 5xx is repeated up to {@code max-retries}
 * times, waiting at most {@code max-retry-wait}: a {@code Retry-After} that asks for more fails the call at once.
 * Every operation is safe to repeat: create looks the envelope up by its transaction id first, void
 * reads the status first, the rest only read. Thread-safe.
 */
public final class DocusignClient {

    private static final Logger LOG = LoggerFactory.getLogger(DocusignClient.class);

    private static final Pattern GUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern ID_TEXT = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final long MAX_JSON_BYTES = 2L * 1024 * 1024;
    private static final Duration TOKEN_MARGIN = Duration.ofSeconds(60);
    private static final Duration JWT_LIFETIME = Duration.ofMinutes(10);
    private static final Duration TRANSACTION_ID_VALIDITY = Duration.ofDays(7);
    private static final int MESSAGE_LENGTH = 300;

    /** The {@code string-variable-limit} of the configuration: the longest text the delegates store as a string. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /** The per-run call counter of the idempotency key derivation; owned by this client, so by its plugin. Not API. */
    public CallPasses callPasses() {
        return callPasses;
    }

    private record Session(String token, Instant expiresAt, String apiRoot) {
        @Override
        public String toString() {
            return "Session[token=****, expiresAt=" + expiresAt + ", apiRoot=" + apiRoot + "]";
        }
    }

    private final CallPasses callPasses = new CallPasses();
    private final DocusignConfig config;
    private final HostPolicy hosts;
    private final DocusignHttp http;
    private final PrivateKey privateKey;
    private final Clock clock;
    private final Sleeper sleeper;
    private final ReentrantLock sessionLock = new ReentrantLock();
    private Session session;

    /** Builds a client with the system clock and real sleeps. */
    public DocusignClient(DocusignConfig config) {
        this(config, Clock.systemUTC(), Sleeper.real());
    }

    /**
     * Builds a client.
     *
     * @throws DocusignException when the configuration is invalid or a host is not allowed
     */
    public DocusignClient(DocusignConfig config, Clock clock, Sleeper sleeper) {
        this.config = Objects.requireNonNull(config, "config").validate();
        this.clock = Objects.requireNonNull(clock, "clock");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
        if (!ID_TEXT.matcher(config.getAccountId().trim()).matches()) {
            throw new DocusignException("docusign: account-id must be the account's GUID");
        }
        this.hosts = new HostPolicy(config.getAllowedHosts(), config.isAllowInsecureHttp());
        hosts.require(authBase(), "the OAuth host");
        if (config.getBaseUri() != null && !config.getBaseUri().isBlank()) {
            hosts.require(config.getBaseUri().trim(), "base-uri");
        }
        this.privateKey = Rsa.parsePrivateKey(config.privateKey());
        this.http = new DocusignHttp(config.getConnectTimeout());
        if (config.isAllowInsecureHttp()) {
            LOG.warn("DocuSign: allow-insecure-http is set: the OAuth host and the account's base_uri may be reached"
                    + " over plain HTTP, without TLS. Use it for tests and local stand-ins only");
        }
    }

    /** The clock of one connector call: what is left of {@code max-call-duration}. */
    private final class Budget {
        private final long start = System.nanoTime();
        private Duration slept = Duration.ZERO;

        /** Time used: the real time, or the waits asked of the sleeper when that is more (a sleeper that skips). */
        Duration elapsed() {
            Duration real = Duration.ofNanos(System.nanoTime() - start);
            return slept.compareTo(real) > 0 ? slept : real;
        }

        Duration remaining() {
            return config.getMaxCallDuration().minus(elapsed());
        }

        /** The deadline of the next request: {@code request-timeout}, or less when the call has less time left. */
        Duration attemptTimeout() {
            Duration left = remaining();
            if (left.isZero() || left.isNegative()) {
                throw new DocusignException(
                        "docusign: max-call-duration (" + config.getMaxCallDuration() + ") is used up");
            }
            return left.compareTo(config.getRequestTimeout()) < 0 ? left : config.getRequestTimeout();
        }

        void sleptFor(Duration wait) {
            slept = slept.plus(wait);
        }
    }

    // ---------------------------------------------------------------- operations

    /**
     * Creates an envelope from a template, or returns the one an earlier attempt of the same job created.
     *
     * @throws DocusignException when DocuSign refuses or cannot be reached
     */
    public EnvelopeSummary createEnvelope(EnvelopeRequest request) {
        return retrying("create envelope", budget -> {
            EnvelopeSummary existing = findByTransactionId(budget, request.transactionId());
            if (existing != null) {
                LOG.info(
                        "DocuSign envelope for transaction {} exists already, not creating another",
                        request.transactionId());
                return existing;
            }
            Map<String, Object> answer = Json.readObject(
                    utf8(call(budget, "POST", "/envelopes", request.toJson(), "application/json", MAX_JSON_BYTES)));
            return summary(answer, "statusDateTime");
        });
    }

    /** Reads an envelope's status. */
    public EnvelopeSummary getEnvelope(String envelopeId) {
        String id = requireEnvelopeId(envelopeId);
        return retrying("get envelope", budget -> readEnvelope(budget, id));
    }

    /**
     * Downloads the combined PDF of all documents, with the certificate of completion if the account adds it.
     *
     * @return the PDF, at most {@code max-document-bytes}
     */
    public byte[] downloadCombinedDocument(String envelopeId) {
        String id = requireEnvelopeId(envelopeId);
        return retrying(
                "download documents",
                budget -> call(
                        budget,
                        "GET",
                        "/envelopes/" + id + "/documents/combined",
                        null,
                        "application/pdf",
                        config.getMaxDocumentBytes()));
    }

    /**
     * Voids an envelope that is not completed yet; an envelope that is voided already is reported as such, so a
     * retried job succeeds.
     *
     * @throws DocusignException when the envelope is completed or declined, or DocuSign refuses
     */
    public EnvelopeSummary voidEnvelope(String envelopeId, String reason) {
        String id = requireEnvelopeId(envelopeId);
        if (reason == null || reason.isBlank()) {
            throw new DocusignException("docusign: a reason is required to void an envelope");
        }
        return retrying("void envelope", budget -> {
            EnvelopeSummary current = readEnvelope(budget, id);
            String status = current.status() == null ? "" : current.status().toLowerCase(Locale.ROOT);
            if (status.equals("voided")) {
                LOG.info("DocuSign envelope {} is voided already", id);
                return current;
            }
            if (status.equals("completed") || status.equals("declined")) {
                throw new DocusignException("docusign: envelope " + id + " is " + status + " and cannot be voided");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "voided");
            body.put("voidedReason", reason);
            call(budget, "PUT", "/envelopes/" + id, Json.write(body), "application/json", MAX_JSON_BYTES);
            return new EnvelopeSummary(id, "voided", clock.instant().toString(), reason);
        });
    }

    // ---------------------------------------------------------------- reads

    private EnvelopeSummary readEnvelope(Budget budget, String id) {
        Map<String, Object> answer = Json.readObject(
                utf8(call(budget, "GET", "/envelopes/" + id, null, "application/json", MAX_JSON_BYTES)));
        return summary(answer, "statusChangedDateTime");
    }

    private EnvelopeSummary findByTransactionId(Budget budget, String transactionId) {
        String from = clock.instant().minus(TRANSACTION_ID_VALIDITY).toString();
        String path = "/envelopes?transaction_ids=" + enc(transactionId) + "&from_date=" + enc(from);
        Map<String, Object> answer =
                Json.readObject(utf8(call(budget, "GET", path, null, "application/json", MAX_JSON_BYTES)));
        Object envelopes = answer.get("envelopes");
        if (envelopes == null) {
            // DocuSign leaves the field out when no envelope carries the transaction id
            return null;
        }
        if (!(envelopes instanceof List<?> list)) {
            // never read as "none": that would create a second envelope for this job
            throw new DocusignException("docusign: the envelope list of DocuSign has an unexpected shape:"
                    + " 'envelopes' is not a list, so whether the envelope of transaction " + transactionId
                    + " exists is unknown; not creating one");
        }
        if (list.isEmpty()) {
            return null;
        }
        if (!(list.get(0) instanceof Map<?, ?> first)) {
            throw new DocusignException("docusign: the envelope list of DocuSign has an unexpected shape");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> envelope = (Map<String, Object>) first;
        return summary(envelope, "statusChangedDateTime");
    }

    private static EnvelopeSummary summary(Map<String, Object> envelope, String timeField) {
        Object id = envelope.get("envelopeId");
        if (!(id instanceof String text) || !GUID.matcher(text).matches()) {
            throw new DocusignException("docusign: DocuSign's answer has no valid envelopeId");
        }
        return new EnvelopeSummary(
                text,
                string(envelope.get("status")),
                string(envelope.get(timeField)),
                string(envelope.get("voidedReason")));
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }

    private static String requireEnvelopeId(String envelopeId) {
        if (envelopeId == null || !GUID.matcher(envelopeId.trim()).matches()) {
            throw new DocusignException("docusign: envelopeId must be the GUID of an envelope");
        }
        return envelopeId.trim();
    }

    // ---------------------------------------------------------------- HTTP

    /** One authenticated call; a 401 drops the token and repeats the call once with a new one. */
    private byte[] call(Budget budget, String method, String pathAndQuery, String body, String accept, long maxBytes) {
        for (int attempt = 0; ; attempt++) {
            Session current = session(budget);
            Duration deadline = budget.attemptTimeout();
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(current.apiRoot() + pathAndQuery))
                    .timeout(deadline)
                    .header("Authorization", "Bearer " + current.token())
                    .header("Accept", accept);
            if (body == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            }
            DocusignHttp.Response response = http.exchange(builder.build(), maxBytes, deadline);
            if (response.status() == 401 && attempt == 0) {
                invalidate(budget, current);
                continue;
            }
            if (response.status() / 100 != 2) {
                throw apiError(response);
            }
            return response.body();
        }
    }

    private DocusignApiException apiError(DocusignHttp.Response response) {
        String errorCode = null;
        String message = null;
        try {
            Map<String, Object> error = Json.readObject(utf8(response.body()));
            errorCode = string(error.get("errorCode") != null ? error.get("errorCode") : error.get("error"));
            message = string(error.get("message") != null ? error.get("message") : error.get("error_description"));
        } catch (DocusignException e) {
            // not a JSON error body (a proxy page, an empty body): the status alone is reported
            LOG.debug("DocuSign error answer {} has no JSON body: {}", response.status(), e.getMessage());
        }
        Duration retryAfter =
                DocusignHttp.parseRetryAfter(response.retryAfter(), clock).orElse(null);
        return new DocusignApiException(
                "docusign: DocuSign answered " + response.status()
                        + (errorCode != null ? " " + clean(errorCode) : "")
                        + (message != null ? ": " + clean(message) : ""),
                response.status(),
                errorCode == null ? null : clean(errorCode),
                retryAfter);
    }

    private static String clean(String text) {
        String c = text.replaceAll("\\p{Cntrl}", " ");
        return c.length() > MESSAGE_LENGTH ? c.substring(0, MESSAGE_LENGTH) : c;
    }

    private static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- retries

    private <T> T retrying(String operation, Function<Budget, T> action) {
        Budget budget = new Budget();
        for (int attempt = 0; ; attempt++) {
            try {
                return action.apply(budget);
            } catch (DocusignException e) {
                if (!e.isRetryable() || attempt >= config.getMaxRetries()) {
                    throw e;
                }
                Duration wait = waitBefore(e, attempt);
                if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                    LOG.warn(
                            "DocuSign operation '{}' failed ({}) and asks for a wait of {}, longer than max-retry-wait"
                                    + " {}: not waiting, the job's own retry takes over",
                            operation,
                            e.getMessage(),
                            wait,
                            config.getMaxRetryWait());
                    throw tooLongToWait(e, wait);
                }
                // max-call-duration: the next attempt must be able to finish inside it, whatever it takes
                if (budget.elapsed().plus(wait).plus(config.getRequestTimeout()).compareTo(config.getMaxCallDuration())
                        > 0) {
                    LOG.warn(
                            "DocuSign operation '{}' failed ({}); not retrying: another attempt after {} could pass"
                                    + " max-call-duration {}",
                            operation,
                            e.getMessage(),
                            wait,
                            config.getMaxCallDuration());
                    throw e;
                }
                LOG.warn(
                        "DocuSign operation '{}' failed ({}), attempt {} of {}, retrying in {}",
                        operation,
                        e.getMessage(),
                        attempt + 1,
                        config.getMaxRetries() + 1,
                        wait);
                budget.sleptFor(wait);
                try {
                    sleeper.sleep(wait);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new DocusignException("docusign: interrupted while waiting to retry", interrupted);
                }
            }
        }
    }

    /** The failure to throw when the wait asked for is over {@code max-retry-wait}: the same status, with the reason. */
    private DocusignException tooLongToWait(DocusignException e, Duration wait) {
        String reason = e.getMessage() + " (asked to wait " + wait + ", more than max-retry-wait "
                + config.getMaxRetryWait() + ": not retried inside the call)";
        if (e instanceof DocusignApiException api) {
            return new DocusignApiException(reason, api.getStatus(), api.getErrorCode(), api.getRetryAfter());
        }
        return new DocusignException(reason, e, true);
    }

    /** The exponential backoff: {@code retry-delay}, doubled per retry; not capped here. */
    private Duration waitBeforeBackoff(int attempt) {
        return config.getRetryDelay().multipliedBy(1L << Math.min(attempt, 10));
    }

    private Duration waitBefore(DocusignException e, int attempt) {
        if (e instanceof DocusignApiException api && api.getRetryAfter() != null) {
            return api.getRetryAfter();
        }
        return waitBeforeBackoff(attempt); // no Retry-After: the backoff
    }

    // ---------------------------------------------------------------- authentication

    private String authBase() {
        return (config.isAllowInsecureHttp() ? "http://" : "https://") + config.effectiveAuthHost();
    }

    private Session session(Budget budget) {
        Duration left = budget.attemptTimeout();
        boolean locked;
        try {
            locked = sessionLock.tryLock(left.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DocusignException("docusign: interrupted while waiting for the access token", e);
        }
        if (!locked) {
            throw new DocusignException(
                    "docusign: another call was still getting the access token after " + left, null, true);
        }
        try {
            Instant now = clock.instant();
            if (session == null || !now.plus(TOKEN_MARGIN).isBefore(session.expiresAt())) {
                session = openSession(budget, now);
            }
            return session;
        } finally {
            sessionLock.unlock();
        }
    }

    /**
     * Drops the token a 401 refused, waiting for the session lock no longer than the call has left: a thread that is
     * getting a new token holds it for up to two requests, and an unbounded wait would pass {@code max-call-duration}.
     */
    private void invalidate(Budget budget, Session stale) {
        Duration left = budget.attemptTimeout();
        boolean locked;
        try {
            locked = sessionLock.tryLock(left.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DocusignException("docusign: interrupted while waiting to drop a refused access token", e);
        }
        if (!locked) {
            throw new DocusignException(
                    "docusign: another call was still getting the access token after " + left
                            + " (waiting to drop a token DocuSign refused with 401)",
                    null,
                    true);
        }
        try {
            if (session == stale) {
                session = null;
            }
        } finally {
            sessionLock.unlock();
        }
    }

    /** JWT grant, then (unless base-uri is configured) userinfo for the account's base URI. One request each. */
    private Session openSession(Budget budget, Instant now) {
        String assertion = jwt(now);
        String form = "grant_type=" + enc("urn:ietf:params:oauth:grant-type:jwt-bearer") + "&assertion=" + assertion;
        Duration tokenDeadline = budget.attemptTimeout();
        HttpRequest tokenRequest = HttpRequest.newBuilder(URI.create(authBase() + "/oauth/token"))
                .timeout(tokenDeadline)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();
        DocusignHttp.Response tokenResponse = http.exchange(tokenRequest, MAX_JSON_BYTES, tokenDeadline);
        if (tokenResponse.status() != 200) {
            throw tokenError(tokenResponse);
        }
        Map<String, Object> token = Json.readObject(utf8(tokenResponse.body()));
        String accessToken = string(token.get("access_token"));
        if (accessToken == null || accessToken.isBlank() || !(token.get("expires_in") instanceof Number expiresIn)) {
            throw new DocusignException("docusign: the token answer has no access_token and expires_in");
        }
        String baseUri = config.getBaseUri() != null && !config.getBaseUri().isBlank()
                ? config.getBaseUri().trim()
                : baseUriFromUserinfo(budget, accessToken);
        URI base = hosts.require(baseUri, "the base_uri of account " + config.getAccountId());
        String root = base.toString().replaceAll("/+$", "") + "/restapi/v2.1/accounts/"
                + config.getAccountId().trim();
        return new Session(accessToken, now.plusSeconds(expiresIn.longValue()), root);
    }

    private String baseUriFromUserinfo(Budget budget, String accessToken) {
        Duration deadline = budget.attemptTimeout();
        HttpRequest request = HttpRequest.newBuilder(URI.create(authBase() + "/oauth/userinfo"))
                .timeout(deadline)
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .GET()
                .build();
        DocusignHttp.Response response = http.exchange(request, MAX_JSON_BYTES, deadline);
        if (response.status() != 200) {
            throw apiError(response);
        }
        Map<String, Object> userinfo = Json.readObject(utf8(response.body()));
        if (userinfo.get("accounts") instanceof List<?> accounts) {
            for (Object entry : accounts) {
                if (entry instanceof Map<?, ?> account
                        && config.getAccountId().trim().equalsIgnoreCase(string(account.get("account_id")))) {
                    String baseUri = string(account.get("base_uri"));
                    if (baseUri == null || baseUri.isBlank()) {
                        throw new DocusignException(
                                "docusign: userinfo has no base_uri for account " + config.getAccountId());
                    }
                    return baseUri;
                }
            }
        }
        throw new DocusignException("docusign: the user " + config.getUserId() + " has no access to account "
                + config.getAccountId() + " (not in userinfo)");
    }

    private DocusignApiException tokenError(DocusignHttp.Response response) {
        String error = null;
        try {
            error = string(Json.readObject(utf8(response.body())).get("error"));
        } catch (DocusignException e) {
            LOG.debug("DocuSign token error answer {} has no JSON body: {}", response.status(), e.getMessage());
        }
        String hint = "consent_required".equals(error)
                ? " (the user must grant consent to the integration key once: scope signature impersonation)"
                : "";
        return new DocusignApiException(
                "docusign: the token request was refused with " + response.status()
                        + (error != null ? " " + clean(error) : "") + hint,
                response.status(),
                error == null ? null : clean(error),
                DocusignHttp.parseRetryAfter(response.retryAfter(), clock).orElse(null));
    }

    private String jwt(Instant now) {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", config.getIntegrationKey().trim());
        claims.put("sub", config.getUserId().trim());
        claims.put("aud", config.effectiveAuthHost());
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plus(JWT_LIFETIME).getEpochSecond());
        claims.put("scope", "signature impersonation");
        String signingInput =
                Rsa.base64Url(Rsa.utf8(Json.write(header))) + "." + Rsa.base64Url(Rsa.utf8(Json.write(claims)));
        return signingInput + "." + Rsa.base64Url(Rsa.signRs256(privateKey, Rsa.utf8(signingInput)));
    }
}
