/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.provider;

import io.github.kthoms.operaton.connector.pushnotifications.CallBudget;
import io.github.kthoms.operaton.connector.pushnotifications.PushMessage;
import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException;
import io.github.kthoms.operaton.connector.pushnotifications.PushProviderConfig;
import io.github.kthoms.operaton.connector.pushnotifications.PushSendException;
import io.github.kthoms.operaton.connector.pushnotifications.Sleeper;
import io.github.kthoms.operaton.connector.pushnotifications.TokenResult;
import io.github.kthoms.operaton.connector.pushnotifications.internal.Json;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Firebase Cloud Messaging through the HTTP v1 API ({@code https://fcm.googleapis.com}). The OAuth2 access token comes
 * from the service account of the configuration by the JWT bearer grant ({@code RS256}, scope {@code
 * firebase.messaging}); the token endpoint of the key file is used only when it is {@code
 * https://oauth2.googleapis.com}. The access token is cached until a minute before it expires. A token reported as
 * {@code UNREGISTERED}, or {@code INVALID_ARGUMENT} for the token field, is a {@link TokenResult.Status#INVALID_TOKEN}
 * result, not a failure. Thread-safe.
 */
public final class FcmProvider implements PushProvider {

    private static final Logger LOG = LoggerFactory.getLogger(FcmProvider.class);

    static final String SEND_HOST = "https://fcm.googleapis.com";
    static final String TOKEN_HOST = "oauth2.googleapis.com";
    static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    private static final Pattern PROJECT_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");
    private static final int MAX_PAYLOAD_BYTES = 4096;
    private static final Duration REFRESH_MARGIN = Duration.ofSeconds(60);

    private final String name;
    private final Http http;
    private final Clock clock;
    private final String clientEmail;
    private final PrivateKey privateKey;
    private final URI tokenUri;
    private final URI sendUri;

    private final TokenCache accessTokens;

    FcmProvider(String name, PushProviderConfig config, Clock clock, Sleeper sleeper) {
        this.name = name;
        this.clock = clock;
        this.accessTokens = new TokenCache(ID, "OAuth2 access token of push provider '" + name + "' (fcm)", clock);
        Map<String, Object> account = serviceAccount(name, config.getServiceAccountJson());
        this.clientEmail = text(account, "client_email", name);
        String projectId = text(account, "project_id", name);
        if (!PROJECT_ID.matcher(projectId).matches()) {
            throw new PushNotificationsException(
                    "service-account-json of push provider configuration '" + name + "' has an invalid project_id");
        }
        this.privateKey = Keys.privateKey(
                text(account, "private_key", name),
                "RSA",
                "private_key of service-account-json of push provider configuration '" + name + "'");
        Object configuredTokenUri = account.get("token_uri");
        URI keyFileTokenUri = requireGoogleTokenUri(
                configuredTokenUri == null ? "https://" + TOKEN_HOST + "/token" : configuredTokenUri.toString(), name);
        String testBase = config.getTestBaseUrl();
        // the JWT's aud is always the endpoint the assertion is posted to (tokenUri): with test-base-url that is the
        // loopback test endpoint, so an assertion that Google would accept never leaves for it
        if (testBase == null) {
            this.tokenUri = keyFileTokenUri;
            this.sendUri = URI.create(SEND_HOST + "/v1/projects/" + projectId + "/messages:send");
        } else {
            String base = testBase.trim();
            this.tokenUri = URI.create(base + "/token");
            this.sendUri = URI.create(base + "/v1/projects/" + projectId + "/messages:send");
            LOG.warn(
                    "Push provider configuration '{}' sends to the test endpoint {} instead of the Google hosts;"
                            + " test-base-url is for tests only",
                    name,
                    base);
        }
        this.http = new Http(name, ID, config, clock, sleeper, HttpClient.Version.HTTP_1_1);
    }

    /** The provider id. */
    public static final String ID = PushProviderConfig.FCM;

    String sendEndpoint() {
        return sendUri.toString();
    }

    String tokenEndpoint() {
        return tokenUri.toString();
    }

    @Override
    public String id() {
        return ID;
    }

    private static Map<String, Object> serviceAccount(String name, String json) {
        try {
            return Json.readObject(json);
        } catch (PushNotificationsException e) {
            // no cause: the parser's text may quote part of the key file
            throw new PushNotificationsException(
                    "service-account-json of push provider configuration '" + name + "' is not a JSON object");
        }
    }

    private static String text(Map<String, Object> account, String field, String name) {
        Object value = account.get(field);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new PushNotificationsException("service-account-json of push provider configuration '" + name
                    + "' has no '" + field + "': use the key file downloaded for a service account");
        }
        return text;
    }

    private static URI requireGoogleTokenUri(String uri, String name) {
        URI parsed;
        try {
            parsed = URI.create(uri);
        } catch (IllegalArgumentException e) {
            throw new PushNotificationsException(
                    "token_uri of service-account-json of push provider configuration '" + name + "' is not a URL");
        }
        if (!"https".equals(parsed.getScheme())
                || !TOKEN_HOST.equals(parsed.getHost())
                || (parsed.getPort() != -1 && parsed.getPort() != 443)
                || parsed.getUserInfo() != null
                || parsed.getRawFragment() != null) {
            throw new PushNotificationsException("token_uri of service-account-json of push provider configuration '"
                    + name + "' must be an https URL on " + TOKEN_HOST + " (the key is sent there)");
        }
        return parsed;
    }

    @Override
    public void validate(PushMessage message) {
        for (String key : message.data().keySet()) {
            if (key.equals("from")
                    || key.equals("notification")
                    || key.equals("message_type")
                    || key.startsWith("google")
                    || key.startsWith("gcm")) {
                throw new PushNotificationsException("The data key '" + key
                        + "' is reserved by FCM ('from', 'notification', 'message_type' and keys starting with"
                        + " 'google' or 'gcm')");
            }
        }
        int size = Json.write(content(message)).getBytes(StandardCharsets.UTF_8).length;
        if (size > MAX_PAYLOAD_BYTES) {
            throw new PushNotificationsException(
                    "The notification is " + size + " bytes, more than the FCM limit of " + MAX_PAYLOAD_BYTES);
        }
    }

    private static Map<String, Object> content(PushMessage message) {
        Map<String, Object> content = new LinkedHashMap<>();
        Map<String, Object> notification = new LinkedHashMap<>();
        if (message.title() != null) {
            notification.put("title", message.title());
        }
        notification.put("body", message.body());
        content.put("notification", notification);
        if (!message.data().isEmpty()) {
            content.put("data", message.data());
        }
        return content;
    }

    @Override
    public TokenResult send(PushMessage message, String token, CallBudget budget) {
        Map<String, Object> fcm = new LinkedHashMap<>();
        fcm.put("token", token);
        fcm.putAll(content(message));
        if (message.collapseKey() != null) {
            fcm.put("android", Map.of("collapse_key", message.collapseKey()));
            fcm.put("apns", Map.of("headers", Map.of("apns-collapse-id", message.collapseKey())));
        }
        String payload = Json.write(Map.of("message", fcm));
        String rejected = null;
        for (boolean refreshed = false; ; refreshed = true) {
            String bearer = accessToken(rejected, budget);
            Http.Response response = http.postWithRetry(
                    sendUri,
                    Map.of("Authorization", "Bearer " + bearer),
                    "application/json; charset=utf-8",
                    payload,
                    budget);
            if (response.status() == 401 && !refreshed) {
                // the access token may have been revoked or expired early: one request with a new one
                rejected = bearer;
                continue;
            }
            return interpret(response, token);
        }
    }

    private TokenResult interpret(Http.Response response, String token) {
        if (response.successful()) {
            String messageId = null;
            try {
                Object id = Json.readObject(response.body()).get("name");
                messageId = id instanceof String text && !text.isBlank() ? text : null;
            } catch (PushNotificationsException e) {
                // ERR-9: FCM accepted the message; failing now would make a job retry send it again
                LOG.warn(
                        "FCM accepted a message for push provider configuration '{}' but the answer is not a JSON"
                                + " object ({}); the message id is unset",
                        name,
                        e.getClass().getSimpleName());
            }
            if (messageId == null) {
                LOG.warn(
                        "FCM accepted a message for push provider configuration '{}' without a message name; the"
                                + " message id is unset",
                        name);
            }
            return TokenResult.sent(token, messageId);
        }
        String errorCode = null;
        String status = null;
        String message = null;
        boolean tokenViolation = false;
        try {
            Object error = Json.readObject(response.body()).get("error");
            if (error instanceof Map<?, ?> fields) {
                status = fields.get("status") instanceof String s ? s : null;
                message = fields.get("message") instanceof String s ? s : null;
                if (fields.get("details") instanceof List<?> details) {
                    for (Object detail : details) {
                        if (!(detail instanceof Map<?, ?> d)) {
                            continue;
                        }
                        if (d.get("errorCode") instanceof String code) {
                            errorCode = code;
                        }
                        if (d.get("fieldViolations") instanceof List<?> violations) {
                            for (Object violation : violations) {
                                if (violation instanceof Map<?, ?> v
                                        && v.get("field") instanceof String field
                                        && field.toLowerCase(java.util.Locale.ROOT)
                                                .contains("token")) {
                                    tokenViolation = true;
                                }
                            }
                        }
                    }
                }
            }
        } catch (PushNotificationsException e) {
            message = "the error answer is not a JSON object";
        }
        if (errorCode == null) {
            errorCode = status;
        }
        String reason = http.quote(message);
        if (!reason.isEmpty()) {
            // Google's free text can echo request fields (title, body, data), i.e. personal data: never in the
            // exception text, which becomes the incident; the status and the error code say what failed
            LOG.debug(
                    "FCM error text for push provider configuration '{}' (HTTP {}): {}",
                    name,
                    response.status(),
                    reason);
        }
        if ("UNREGISTERED".equals(errorCode)
                || (response.status() == 400 && "INVALID_ARGUMENT".equals(status) && tokenViolation)) {
            return TokenResult.invalid(token, errorCode, reason);
        }
        throw new PushSendException(
                "FCM rejected the notification of push provider configuration '" + name + "' with HTTP "
                        + response.status() + (errorCode == null ? "" : " " + errorCode)
                        + (status == null || status.equals(errorCode) ? "" : " (" + http.quote(status) + ")"),
                ID,
                response.status(),
                false);
    }

    private String accessToken(String rejected, CallBudget budget) {
        return accessTokens.get(rejected, budget, () -> requestAccessToken(budget));
    }

    private TokenCache.Value requestAccessToken(CallBudget budget) {
        Instant now = clock.instant();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", clientEmail);
        claims.put("scope", SCOPE);
        claims.put("aud", tokenUri.toString());
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plus(Duration.ofHours(1)).getEpochSecond());
        String assertion = Keys.jwt("RS256", privateKey, header, claims);
        String form =
                "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                        + "&assertion=" + URLEncoder.encode(assertion, StandardCharsets.UTF_8);
        Http.Response response = http.postWithRetry(
                tokenUri, Map.of(), "application/x-www-form-urlencoded; charset=utf-8", form, budget);
        if (!response.successful()) {
            String code = null;
            try {
                Object error = Json.readObject(response.body()).get("error");
                code = error instanceof String s ? http.quote(s) : null;
            } catch (PushNotificationsException e) {
                code = "unreadable answer";
            }
            throw new PushSendException(
                    "Google rejected the OAuth2 token request of push provider configuration '" + name + "' with HTTP "
                            + response.status() + (code == null ? "" : " (" + code + ")")
                            + ": check the service account key and the clock",
                    ID,
                    response.status(),
                    false);
        }
        Map<String, Object> answer;
        try {
            answer = Json.readObject(response.body());
        } catch (PushNotificationsException e) {
            throw new PushSendException(
                    "The OAuth2 token answer for push provider configuration '" + name + "' is not a JSON object",
                    ID,
                    response.status(),
                    false);
        }
        if (!(answer.get("access_token") instanceof String token) || token.isBlank()) {
            throw new PushSendException(
                    "The OAuth2 token answer for push provider configuration '" + name + "' has no access_token",
                    ID,
                    response.status(),
                    false);
        }
        if (!(answer.get("expires_in") instanceof Number seconds) || seconds.longValue() <= 0) {
            throw new PushSendException(
                    "The OAuth2 token answer for push provider configuration '" + name + "' has no positive expires_in",
                    ID,
                    response.status(),
                    false);
        }
        Duration lifetime = Duration.ofSeconds(Math.min(seconds.longValue(), 86_400));
        return new TokenCache.Value(token, now.plus(lifetime).minus(REFRESH_MARGIN));
    }
}
