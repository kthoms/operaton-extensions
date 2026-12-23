/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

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
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The DocuSign eSignature REST API v2.1 over the JDK HTTP client: JWT grant authentication with a thread-safe token
 * cache, and the four operations of the connector. Every network call has a connect timeout, a request timeout and a
 * cap on its whole duration, including the OAuth calls; the host of the account's {@code base_uri} must be on the
 * allow-list; a timeout, 429 or 5xx is repeated up to {@code max-retries} times, waiting a capped {@code
 * Retry-After}. Every operation is safe to repeat: create looks the envelope up by its transaction id first, void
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

    private record Session(String token, Instant expiresAt, String apiRoot) {}

    private final DocusignConfig config;
    private final HostPolicy hosts;
    private final DocusignHttp http;
    private final PrivateKey privateKey;
    private final Clock clock;
    private final Sleeper sleeper;
    private final Object sessionLock = new Object();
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
        this.http = new DocusignHttp(config.getConnectTimeout(), config.getMaxCallDuration());
    }

    // ---------------------------------------------------------------- operations

    /**
     * Creates an envelope from a template, or returns the one an earlier attempt of the same job created.
     *
     * @throws DocusignException when DocuSign refuses or cannot be reached
     */
    public EnvelopeSummary createEnvelope(EnvelopeRequest request) {
        return retrying("create envelope", () -> {
            EnvelopeSummary existing = findByTransactionId(request.transactionId());
            if (existing != null) {
                LOG.info(
                        "DocuSign envelope for transaction {} exists already, not creating another",
                        request.transactionId());
                return existing;
            }
            Map<String, Object> answer = Json.readObject(
                    utf8(call("POST", "/envelopes", request.toJson(), "application/json", MAX_JSON_BYTES)));
            return summary(answer, "statusDateTime");
        });
    }

    /** Reads an envelope's status. */
    public EnvelopeSummary getEnvelope(String envelopeId) {
        String id = requireEnvelopeId(envelopeId);
        return retrying("get envelope", () -> readEnvelope(id));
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
                () -> call(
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
        return retrying("void envelope", () -> {
            EnvelopeSummary current = readEnvelope(id);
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
            call("PUT", "/envelopes/" + id, Json.write(body), "application/json", MAX_JSON_BYTES);
            return new EnvelopeSummary(id, "voided", clock.instant().toString(), reason);
        });
    }

    // ---------------------------------------------------------------- reads

    private EnvelopeSummary readEnvelope(String id) {
        Map<String, Object> answer =
                Json.readObject(utf8(call("GET", "/envelopes/" + id, null, "application/json", MAX_JSON_BYTES)));
        return summary(answer, "statusChangedDateTime");
    }

    private EnvelopeSummary findByTransactionId(String transactionId) {
        String from = clock.instant().minus(TRANSACTION_ID_VALIDITY).toString();
        String path = "/envelopes?transaction_ids=" + enc(transactionId) + "&from_date=" + enc(from);
        Map<String, Object> answer = Json.readObject(utf8(call("GET", path, null, "application/json", MAX_JSON_BYTES)));
        Object envelopes = answer.get("envelopes");
        if (envelopes == null) {
            return null;
        }
        if (!(envelopes instanceof List<?> list) || list.isEmpty()) {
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
    private byte[] call(String method, String pathAndQuery, String body, String accept, long maxBytes) {
        for (int attempt = 0; ; attempt++) {
            Session current = session();
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(current.apiRoot() + pathAndQuery))
                    .timeout(config.getRequestTimeout())
                    .header("Authorization", "Bearer " + current.token())
                    .header("Accept", accept);
            if (body == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            }
            DocusignHttp.Response response = http.exchange(builder.build(), maxBytes);
            if (response.status() == 401 && attempt == 0) {
                invalidate(current);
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
                DocusignHttp.parseRetryAfter(response.retryAfter()).orElse(null);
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

    private <T> T retrying(String operation, Supplier<T> action) {
        for (int attempt = 0; ; attempt++) {
            try {
                return action.get();
            } catch (DocusignException e) {
                if (!e.isRetryable() || attempt >= config.getMaxRetries()) {
                    throw e;
                }
                Duration wait = waitBefore(e, attempt);
                LOG.warn(
                        "DocuSign operation '{}' failed ({}), attempt {} of {}, retrying in {}",
                        operation,
                        e.getMessage(),
                        attempt + 1,
                        config.getMaxRetries() + 1,
                        wait);
                try {
                    sleeper.sleep(wait);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new DocusignException("docusign: interrupted while waiting to retry", interrupted);
                }
            }
        }
    }

    private Duration waitBefore(DocusignException e, int attempt) {
        Duration cap = config.getMaxRetryAfter();
        Duration wait;
        if (e instanceof DocusignApiException api && api.getRetryAfter() != null) {
            wait = api.getRetryAfter();
        } else {
            wait = Duration.ofMillis(500L << Math.min(attempt, 10));
        }
        return wait.compareTo(cap) > 0 ? cap : wait;
    }

    // ---------------------------------------------------------------- authentication

    private String authBase() {
        return (config.isAllowInsecureHttp() ? "http://" : "https://") + config.effectiveAuthHost();
    }

    private Session session() {
        synchronized (sessionLock) {
            Instant now = clock.instant();
            if (session == null || !now.plus(TOKEN_MARGIN).isBefore(session.expiresAt())) {
                session = openSession(now);
            }
            return session;
        }
    }

    private void invalidate(Session stale) {
        synchronized (sessionLock) {
            if (session == stale) {
                session = null;
            }
        }
    }

    /** JWT grant, then (unless base-uri is configured) userinfo for the account's base URI. One attempt each. */
    private Session openSession(Instant now) {
        String assertion = jwt(now);
        String form = "grant_type=" + enc("urn:ietf:params:oauth:grant-type:jwt-bearer") + "&assertion=" + assertion;
        HttpRequest tokenRequest = HttpRequest.newBuilder(URI.create(authBase() + "/oauth/token"))
                .timeout(config.getRequestTimeout())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();
        DocusignHttp.Response tokenResponse = http.exchange(tokenRequest, MAX_JSON_BYTES);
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
                : baseUriFromUserinfo(accessToken);
        URI base = hosts.require(baseUri, "the base_uri of account " + config.getAccountId());
        String root = base.toString().replaceAll("/+$", "") + "/restapi/v2.1/accounts/"
                + config.getAccountId().trim();
        return new Session(accessToken, now.plusSeconds(expiresIn.longValue()), root);
    }

    private String baseUriFromUserinfo(String accessToken) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(authBase() + "/oauth/userinfo"))
                .timeout(config.getRequestTimeout())
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .GET()
                .build();
        DocusignHttp.Response response = http.exchange(request, MAX_JSON_BYTES);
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
                DocusignHttp.parseRetryAfter(response.retryAfter()).orElse(null));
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
