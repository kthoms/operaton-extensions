/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import io.github.kthoms.operaton.connector.pushnotifications.internal.Json;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The configuration of one named push provider account. A mutable bean for property binding (Spring, {@code
 * operaton.cfg.xml}); {@link PushRegistry} validates it and reads it once at startup. Which properties apply depends on
 * {@link #getProvider()}; see the README's Configuration section. {@link #toString()} never shows a secret.
 */
public class PushProviderConfig {

    /** The provider id of Firebase Cloud Messaging (HTTP v1). */
    public static final String FCM = "fcm";

    /** The provider id of the Apple Push Notification service. */
    public static final String APNS = "apns";

    /** The APNs production host's environment name. */
    public static final String PRODUCTION = "production";

    /** The APNs development host's environment name. */
    public static final String SANDBOX = "sandbox";

    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Duration MAX_DURATION = Duration.ofMinutes(10);

    private String provider;
    private String serviceAccountJson;
    private String privateKey;
    private String keyId;
    private String teamId;
    private String topic;
    private String environment = PRODUCTION;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private Duration maxRetryWait = Duration.ofSeconds(30);
    private int maxAttempts = 3;
    private String testBaseUrl;

    /**
     * Checks the configuration of the provider named {@code name} and fails with every problem found.
     *
     * @throws PushNotificationsException when it is invalid
     */
    public void validate(String name) {
        List<String> problems = new ArrayList<>();
        String id = providerId();
        if (id == null || !Set.of(FCM, APNS).contains(id)) {
            problems.add("provider must be fcm or apns, not '" + provider + "'");
        } else if (FCM.equals(id)) {
            if (isBlank(serviceAccountJson)) {
                problems.add("service-account-json is required for fcm: the content of the service account key file");
            }
            rejectSet(problems, "private-key", privateKey, "apns");
            rejectSet(problems, "key-id", keyId, "apns");
            rejectSet(problems, "team-id", teamId, "apns");
            rejectSet(problems, "topic", topic, "apns");
        } else {
            if (isBlank(privateKey)) {
                problems.add("private-key is required for apns: the content of the .p8 key file");
            }
            if (isBlank(keyId) || !keyId.matches("[A-Z0-9]{10}")) {
                problems.add("key-id is required for apns: the 10 characters of the key's id");
            }
            if (isBlank(teamId) || !teamId.matches("[A-Z0-9]{10}")) {
                problems.add("team-id is required for apns: the 10 characters of the Apple developer team id");
            }
            if (isBlank(topic) || !topic.matches("[A-Za-z0-9.\\-_]{1,255}")) {
                problems.add("topic is required for apns: the app's bundle id");
            }
            if (!Set.of(PRODUCTION, SANDBOX).contains(environment == null ? "" : environment.trim())) {
                problems.add("environment must be production or sandbox, not '" + environment + "'");
            }
            rejectSet(problems, "service-account-json", serviceAccountJson, "fcm");
        }
        requireDuration(connectTimeout, "connect-timeout", problems);
        requireDuration(requestTimeout, "request-timeout", problems);
        requireDuration(maxCallDuration, "max-call-duration", problems);
        if (requestTimeout != null && maxCallDuration != null && maxCallDuration.compareTo(requestTimeout) < 0) {
            problems.add("max-call-duration must be at least request-timeout");
        }
        if (maxRetryWait == null || maxRetryWait.isNegative() || maxRetryWait.compareTo(MAX_DURATION) > 0) {
            problems.add("max-retry-wait must be between 0 and 10 minutes");
        }
        if (maxAttempts < 1 || maxAttempts > 10) {
            problems.add("max-attempts must be between 1 and 10");
        }
        if (testBaseUrl != null) {
            URI uri = null;
            try {
                uri = URI.create(testBaseUrl.trim());
            } catch (IllegalArgumentException e) {
                problems.add("test-base-url is not a URL");
            }
            if (uri != null
                    && (!"http".equals(uri.getScheme())
                            || uri.getHost() == null
                            || !LOOPBACK.contains(uri.getHost())
                            || uri.getUserInfo() != null
                            || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                            || uri.getRawQuery() != null)) {
                problems.add("test-base-url must be http://localhost, http://127.0.0.1 or http://[::1] with an"
                        + " optional port and no path: it exists for tests only");
            }
        }
        if (!problems.isEmpty()) {
            throw new PushNotificationsException(
                    "Invalid push provider configuration '" + name + "': " + String.join("; ", problems));
        }
    }

    private static void rejectSet(List<String> problems, String property, String value, String owner) {
        if (!isBlank(value)) {
            problems.add(property + " applies to " + owner + " only");
        }
    }

    private static void requireDuration(Duration value, String property, List<String> problems) {
        if (value == null || value.isZero() || value.isNegative() || value.compareTo(MAX_DURATION) > 0) {
            problems.add(property + " must be positive and at most 10 minutes");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** A copy of every property, so the registry keeps what it validated even when the caller's bean changes later. */
    public PushProviderConfig copy() {
        PushProviderConfig copy = new PushProviderConfig();
        copy.provider = provider;
        copy.serviceAccountJson = serviceAccountJson;
        copy.privateKey = privateKey;
        copy.keyId = keyId;
        copy.teamId = teamId;
        copy.topic = topic;
        copy.environment = environment;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.maxRetryWait = maxRetryWait;
        copy.maxAttempts = maxAttempts;
        copy.testBaseUrl = testBaseUrl;
        return copy;
    }

    /** The normalised provider id, or {@code null}. */
    public String providerId() {
        return provider == null ? null : provider.trim().toLowerCase(Locale.ROOT);
    }

    /** The secrets of this configuration, for removal from texts. */
    public List<String> secrets() {
        List<String> secrets = new ArrayList<>();
        if (!isBlank(serviceAccountJson)) {
            secrets.add(serviceAccountJson);
            addBarePrivateKey(secrets, serviceAccountJson);
        }
        if (!isBlank(privateKey)) {
            secrets.add(privateKey);
            // the key as the provider reads it: a literal \n is a line break (as Keys.privateKey does)
            String normalised = privateKey.replace("\\n", "\n");
            if (!normalised.equals(privateKey)) {
                secrets.add(normalised);
                if (!normalised.strip().equals(normalised)) {
                    secrets.add(normalised.strip());
                }
            }
        }
        return secrets;
    }

    /**
     * The {@code private_key} value of the key file, bare (PEM text) and as it is escaped inside the JSON, so an error
     * text that quotes only the key is cleaned as well. A key file that is not a JSON object has none: the provider
     * refuses it at startup, quoting nothing of it.
     */
    private static void addBarePrivateKey(List<String> secrets, String json) {
        Object key;
        try {
            key = Json.readObject(json).get("private_key");
        } catch (PushNotificationsException e) {
            return;
        }
        if (key instanceof String pem && !pem.isBlank()) {
            String escaped = Json.write(pem);
            secrets.add(pem);
            if (!pem.strip().equals(pem)) {
                // a text that quotes the key without its trailing line break is cleaned too
                secrets.add(pem.strip());
            }
            secrets.add(escaped.substring(1, escaped.length() - 1));
        }
    }

    /** {@code fcm} or {@code apns}. */
    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    /** FCM: the content of the service account key file (JSON); a secret. */
    public String getServiceAccountJson() {
        return serviceAccountJson;
    }

    public void setServiceAccountJson(String serviceAccountJson) {
        this.serviceAccountJson = serviceAccountJson;
    }

    /** APNs: the content of the {@code .p8} authentication key file (PKCS #8 PEM); a secret. */
    public String getPrivateKey() {
        return privateKey;
    }

    public void setPrivateKey(String privateKey) {
        this.privateKey = privateKey;
    }

    /** APNs: the id of the authentication key (10 characters). */
    public String getKeyId() {
        return keyId;
    }

    public void setKeyId(String keyId) {
        this.keyId = keyId;
    }

    /** APNs: the Apple developer team id (10 characters). */
    public String getTeamId() {
        return teamId;
    }

    public void setTeamId(String teamId) {
        this.teamId = teamId;
    }

    /** APNs: the topic, normally the app's bundle id. */
    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    /** APNs: {@code production} (default) or {@code sandbox}; it fixes the host. */
    public String getEnvironment() {
        return environment;
    }

    public void setEnvironment(String environment) {
        this.environment = environment;
    }

    /** The time to connect to the provider (default 10 s). */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** The time one request may take, answer included (default 30 s). */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** The time a whole connector call may take, token requests and waits included (default 2 min). */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /** The longest {@code Retry-After} that is waited for inside the call; a longer one fails the call (default 30 s). */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /** The attempts per device token for a rate limit or a server error, 1 to 10 (default 3). */
    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    /**
     * For tests only: a loopback origin ({@code http://localhost:<port>}) that replaces the provider hosts, the
     * OAuth2 token endpoint of FCM included. Never set it in production; the production hosts are fixed.
     */
    public String getTestBaseUrl() {
        return testBaseUrl;
    }

    public void setTestBaseUrl(String testBaseUrl) {
        // a blank value (an unset environment variable in a placeholder) means: not set
        this.testBaseUrl = testBaseUrl == null || testBaseUrl.isBlank() ? null : testBaseUrl;
    }

    @Override
    public String toString() {
        return "PushProviderConfig{provider=" + provider + ", environment=" + environment + ", secrets=***}";
    }
}
