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
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Apple Push Notification service with token-based authentication: an {@code ES256} JSON Web Token signed with the
 * {@code .p8} key, key id and team id of the configuration, renewed after 45 minutes (Apple accepts a token for at most
 * 60 minutes and refuses one renewed more often than every 20 minutes). The host is fixed by the configured
 * environment ({@code api.push.apple.com} or {@code api.sandbox.push.apple.com}) and the exchange must use HTTP/2. A
 * device token that APNs answers with {@code 410} or {@code BadDeviceToken} is a {@link
 * TokenResult.Status#INVALID_TOKEN} result, not a failure. Thread-safe.
 */
public final class ApnsProvider implements PushProvider {

    private static final Logger LOG = LoggerFactory.getLogger(ApnsProvider.class);

    /** The provider id. */
    public static final String ID = PushProviderConfig.APNS;

    static final String PRODUCTION_HOST = "https://api.push.apple.com";
    static final String SANDBOX_HOST = "https://api.sandbox.push.apple.com";
    private static final Pattern DEVICE_TOKEN = Pattern.compile("[0-9a-fA-F]{32,200}");
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(45);
    private static final int MAX_PAYLOAD_BYTES = 4096;
    private static final Set<String> INVALID_TOKEN_REASONS = Set.of("BadDeviceToken", "DeviceTokenNotForTopic");

    private final String name;
    private final Http http;
    private final Clock clock;
    private final String keyId;
    private final String teamId;
    private final String topic;
    private final PrivateKey privateKey;
    private final String baseUri;
    private final boolean testEndpoint;

    private final TokenCache providerTokens;

    ApnsProvider(String name, PushProviderConfig config, Clock clock, Sleeper sleeper) {
        this.name = name;
        this.clock = clock;
        this.providerTokens = new TokenCache(ID, "provider token of push provider '" + name + "' (apns)", clock);
        this.keyId = config.getKeyId();
        this.teamId = config.getTeamId();
        this.topic = config.getTopic();
        this.privateKey = Keys.privateKey(
                config.getPrivateKey(), "EC", "private-key of push provider configuration '" + name + "'");
        // a signature with the key proves at startup that it is a usable P-256 key
        Keys.jwt("ES256", privateKey, Map.of("alg", "ES256", "kid", keyId), Map.of("iss", teamId));
        this.testEndpoint = config.getTestBaseUrl() != null;
        if (testEndpoint) {
            this.baseUri = config.getTestBaseUrl().trim();
            LOG.warn(
                    "Push provider configuration '{}' sends to the test endpoint {} instead of Apple's hosts;"
                            + " test-base-url is for tests only",
                    name,
                    baseUri);
        } else {
            this.baseUri =
                    PushProviderConfig.SANDBOX.equals(config.getEnvironment().trim()) ? SANDBOX_HOST : PRODUCTION_HOST;
        }
        this.http = new Http(name, ID, config, clock, sleeper, HttpClient.Version.HTTP_2);
    }

    String endpoint() {
        return baseUri;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void validate(PushMessage message) {
        if (message.data().containsKey("aps")) {
            throw new PushNotificationsException("The data key 'aps' is reserved by APNs");
        }
        int size = Json.write(payload(message)).getBytes(StandardCharsets.UTF_8).length;
        if (size > MAX_PAYLOAD_BYTES) {
            throw new PushNotificationsException(
                    "The notification is " + size + " bytes, more than the APNs limit of " + MAX_PAYLOAD_BYTES);
        }
    }

    private static Map<String, Object> payload(PushMessage message) {
        Map<String, Object> alert = new LinkedHashMap<>();
        if (message.title() != null) {
            alert.put("title", message.title());
        }
        alert.put("body", message.body());
        Map<String, Object> aps = new LinkedHashMap<>();
        aps.put("alert", alert);
        aps.put("sound", "default");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("aps", aps);
        payload.putAll(message.data());
        return payload;
    }

    @Override
    public TokenResult send(PushMessage message, String token, CallBudget budget) {
        if (!DEVICE_TOKEN.matcher(token).matches()) {
            return TokenResult.invalid(token, "BadDeviceToken", "not a hexadecimal APNs device token");
        }
        String body = Json.write(payload(message));
        String apnsId = UUID.randomUUID().toString();
        URI uri = URI.create(baseUri + "/3/device/" + token);
        String rejected = null;
        for (boolean refreshed = false; ; refreshed = true) {
            String bearer = providerToken(rejected, budget);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("authorization", "bearer " + bearer);
            headers.put("apns-topic", topic);
            headers.put("apns-push-type", "alert");
            headers.put("apns-priority", "10");
            headers.put("apns-id", apnsId);
            if (message.collapseKey() != null) {
                headers.put("apns-collapse-id", message.collapseKey());
            }
            Http.Response response = http.postWithRetry(uri, headers, "application/json", body, budget);
            requireHttp2(response);
            String reason = reason(response);
            if (response.status() == 403 && "ExpiredProviderToken".equals(reason) && !refreshed) {
                rejected = bearer;
                continue;
            }
            return interpret(response, reason, token, apnsId);
        }
    }

    /**
     * APNs speaks HTTP/2 only; an answer over another version means something else answered. The check is skipped for
     * {@code test-base-url}, because WireMock cannot be reached over HTTP/2 by {@code java.net.http.HttpClient}
     * without TLS (the JDK client upgrades from HTTP/1.1 only for requests without a body). A 2xx answer over
     * another version is logged at WARN and still counts as accepted: failing the call would make a retry notify the
     * device again.
     */
    void requireHttp2(Http.Response response) {
        if (testEndpoint || response.version() == HttpClient.Version.HTTP_2) {
            return;
        }
        if (response.status() / 100 == 2) {
            // the notification was accepted: failing the call would make a retry notify the device again
            LOG.warn(
                    "APNs answered {} with {} (status {}); HTTP/2 is expected, the accepted notification is counted as sent",
                    http.describe(),
                    response.version(),
                    response.status());
        } else {
            throw new PushSendException(
                    "APNs answered " + http.describe() + " with " + response.version() + "; HTTP/2 is required",
                    ID,
                    response.status(),
                    false);
        }
    }

    private String reason(Http.Response response) {
        if (response.body().isBlank()) {
            return null;
        }
        try {
            return Json.readObject(response.body()).get("reason") instanceof String text ? http.quote(text) : null;
        } catch (PushNotificationsException e) {
            return null;
        }
    }

    private static boolean unreadable(Http.Response response) {
        if (response.body().isBlank()) {
            return false;
        }
        try {
            Json.readObject(response.body());
            return false;
        } catch (PushNotificationsException e) {
            return true;
        }
    }

    private TokenResult interpret(Http.Response response, String reason, String token, String apnsId) {
        if (response.successful()) {
            String id = response.header("apns-id");
            return TokenResult.sent(token, id == null ? apnsId : id);
        }
        if (response.status() == 410
                || (response.status() == 400 && reason != null && INVALID_TOKEN_REASONS.contains(reason))) {
            return TokenResult.invalid(token, reason == null ? "Unregistered" : reason, reason == null ? "" : reason);
        }
        throw new PushSendException(
                "APNs rejected the notification of push provider configuration '" + name + "' with HTTP "
                        + response.status() + (reason == null ? "" : " " + reason)
                        + (reason == null && unreadable(response) ? " (the error answer is not a JSON object)" : ""),
                ID,
                response.status(),
                false);
    }

    private String providerToken(String rejected, CallBudget budget) {
        return providerTokens.get(rejected, budget, () -> {
            Instant now = clock.instant();
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("alg", "ES256");
            header.put("kid", keyId);
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("iss", teamId);
            claims.put("iat", now.getEpochSecond());
            return new TokenCache.Value(Keys.jwt("ES256", privateKey, header, claims), now.plus(TOKEN_LIFETIME));
        });
    }
}
