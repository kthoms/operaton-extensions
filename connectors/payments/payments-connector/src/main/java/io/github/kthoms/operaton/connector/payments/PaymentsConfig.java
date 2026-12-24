/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import io.github.kthoms.operaton.connector.payments.internal.Redirects;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Configuration of one named connection: which payment provider, its credentials and how to call it. Validated when
 * the registry is built, so an invalid configuration stops the engine at startup. The secrets are never part of
 * {@link #toString()} or of an exception message.
 *
 * <p>The host is fixed per provider and environment (see {@link Provider}); {@code test-base-url} replaces it for
 * tests against a local stub and accepts a loopback address only, so a secret never goes to another host.
 *
 * <p>Plain bean (getters and setters) so it binds from Spring Boot properties and from an engine plugin
 * configuration. Not thread-safe to change. The registry validates and keeps a {@link #copy() copy}, so a later
 * change of the bean never reaches a running client.
 */
public class PaymentsConfig {

    /** The payment providers. */
    public enum Provider {
        /** Adyen Checkout API: payment links and the modifications of a payment. */
        ADYEN,
        /** Mollie Payments API. */
        MOLLIE,
        /** PayPal Orders v2 and Payments v2. */
        PAYPAL
    }

    /** The environment of the provider. The default is {@link #TEST}, so a live key is an explicit choice. */
    public enum Environment {
        /** The provider's test (sandbox) environment. */
        TEST,
        /** The provider's live environment. */
        LIVE
    }

    /** The default name of the message that a notification correlates. */
    public static final String DEFAULT_MESSAGE_NAME = "payments-notification";

    /** The default process variable a notification's merchant reference is matched against. */
    public static final String DEFAULT_CORRELATION_VARIABLE = "paymentReference";

    /** Largest {@code connect-timeout}. */
    public static final Duration MAX_CONNECT_TIMEOUT = Duration.ofMinutes(1);

    /** Largest {@code retry-delay}. */
    public static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(1);

    /** Largest {@code max-retry-wait}. */
    public static final Duration MAX_RETRY_WAIT = Duration.ofMinutes(5);

    /** Largest accepted {@code max-response-bytes}: 64 MiB. */
    public static final long MAX_RESPONSE_BYTES_LIMIT = 64L * 1024 * 1024;

    private static final Pattern SECRET = Pattern.compile("[\\x21-\\x7E]{1,512}");
    private static final Pattern HEX_KEY = Pattern.compile("([0-9A-Fa-f]{2}){16,128}");
    private static final Pattern MERCHANT = Pattern.compile("[A-Za-z0-9_\\-]{1,128}");
    private static final Pattern URL_PREFIX = Pattern.compile("[A-Za-z0-9]{1,64}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_.\\-]{0,127}");

    private Provider provider;
    private Environment environment = Environment.TEST;
    private String apiKey;
    private String merchantAccount;
    private String adyenUrlPrefix;
    private String hmacKey;
    private String clientId;
    private String clientSecret;
    private String webhookId;
    private String notificationUrl;
    private String testBaseUrl;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(5);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private Duration maxOperationDuration = Duration.ofMinutes(5);
    private long maxResponseBytes = 1024L * 1024;
    private List<String> allowedReturnUrls = new ArrayList<>();
    private String messageName = DEFAULT_MESSAGE_NAME;
    private String correlationVariable = DEFAULT_CORRELATION_VARIABLE;
    private int notificationMaxConcurrent = 4;
    private int notificationMaxPerMinute = 120;

    /** The provider of this connection. Required. */
    public Provider getProvider() {
        return provider;
    }

    public void setProvider(Provider provider) {
        this.provider = provider;
    }

    /** The environment, default {@code TEST}. Selects the provider's host; Mollie's key prefix must match it. */
    public Environment getEnvironment() {
        return environment;
    }

    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    /** Adyen and Mollie: the API key. Required for both; never logged. */
    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    /** Adyen: the merchant account the payments belong to. Required for {@code adyen}. */
    public String getMerchantAccount() {
        return merchantAccount;
    }

    public void setMerchantAccount(String merchantAccount) {
        this.merchantAccount = merchantAccount;
    }

    /** Adyen: the live URL prefix of the account (the part before {@code -checkout-live}). Required for LIVE. */
    public String getAdyenUrlPrefix() {
        return adyenUrlPrefix;
    }

    public void setAdyenUrlPrefix(String adyenUrlPrefix) {
        this.adyenUrlPrefix = adyenUrlPrefix;
    }

    /**
     * Adyen: the HMAC key of the standard webhook, a hexadecimal string (16 to 128 bytes). Needed to accept Adyen
     * notifications; never logged.
     */
    public String getHmacKey() {
        return hmacKey;
    }

    public void setHmacKey(String hmacKey) {
        this.hmacKey = hmacKey;
    }

    /** PayPal: the client id of the REST app. Required for {@code paypal}. */
    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    /** PayPal: the client secret of the REST app. Required for {@code paypal}; never logged. */
    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = clientSecret;
    }

    /** PayPal: the id of the webhook that PayPal signs notifications for. Needed to accept PayPal notifications. */
    public String getWebhookId() {
        return webhookId;
    }

    public void setWebhookId(String webhookId) {
        this.webhookId = webhookId;
    }

    /**
     * Mollie: the public URL Mollie calls when a payment changes ({@code webhookUrl} of the payment), an absolute
     * {@code https} URL ({@code http} only for a loopback host) without credentials, query or fragment. Needed to
     * receive Mollie notifications.
     */
    public String getNotificationUrl() {
        return notificationUrl;
    }

    public void setNotificationUrl(String notificationUrl) {
        this.notificationUrl = notificationUrl;
    }

    /**
     * For tests only: replaces the provider's host, for a local stub. Accepted for a loopback host only ({@code http}
     * or {@code https}); there is no other way to point a connection at a different host.
     */
    public String getTestBaseUrl() {
        return testBaseUrl;
    }

    public void setTestBaseUrl(String testBaseUrl) {
        this.testBaseUrl = testBaseUrl;
    }

    /** Time allowed to open a connection, default 5 seconds. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time allowed for one attempt, request sent to the whole response body read, default 30 seconds. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** Retries after a throttled (429), failed (5xx) or interrupted attempt, 0 to 10, default 2. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** First wait before a retry when the provider names none; doubled for every further retry. Default 500 ms. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /** Longest single wait before a retry; a longer wait (also one the provider asks for) ends the retries. Default 5 seconds. */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest one HTTP call may take across all its attempts, including the waits between them (the token call
     * too). At least {@code request-timeout}, at most 1 hour; default 2 minutes.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * The longest one operation may take across all the HTTP calls it makes (token, lookups, the effect itself). At
     * least {@code max-call-duration}, at most 1 hour; default 5 minutes.
     */
    public Duration getMaxOperationDuration() {
        return maxOperationDuration;
    }

    public void setMaxOperationDuration(Duration maxOperationDuration) {
        this.maxOperationDuration = maxOperationDuration;
    }

    /** Largest response body read, in bytes; a larger body fails the call. Default 1 MiB, at most 64 MiB. */
    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(long maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    /**
     * The addresses the provider may send the customer back to after checkout: absolute {@code https} URLs ({@code
     * http} only for a loopback host) without credentials, query or fragment, each naming a scheme, host, port and
     * path prefix (see {@code README.md}, "Return URL allow-list"). A {@code returnUrl} that matches none fails the
     * call, and so does every payment creation while the list is empty.
     */
    public List<String> getAllowedReturnUrls() {
        return allowedReturnUrls;
    }

    public void setAllowedReturnUrls(List<String> allowedReturnUrls) {
        this.allowedReturnUrls = allowedReturnUrls;
    }

    /** The name of the message a verified notification is correlated with, default {@value #DEFAULT_MESSAGE_NAME}. */
    public String getMessageName() {
        return messageName;
    }

    public void setMessageName(String messageName) {
        this.messageName = messageName;
    }

    /**
     * The process variable the notification's merchant reference is matched against, default {@value
     * #DEFAULT_CORRELATION_VARIABLE}: the process instances that wait for the message and hold this variable with
     * the reference as its value receive it.
     */
    public String getCorrelationVariable() {
        return correlationVariable;
    }

    public void setCorrelationVariable(String correlationVariable) {
        this.correlationVariable = correlationVariable;
    }

    /**
     * Mollie and PayPal: the most notifications of this connection that are verified at the same moment, 1 to 64,
     * default 4. Their verification calls the provider's API with this connection's credentials, and the endpoint is
     * public, so one more is answered {@code 503} at once (the provider retries a real delivery). Adyen's HMAC check is
     * local and not limited.
     */
    public int getNotificationMaxConcurrent() {
        return notificationMaxConcurrent;
    }

    public void setNotificationMaxConcurrent(int notificationMaxConcurrent) {
        this.notificationMaxConcurrent = notificationMaxConcurrent;
    }

    /**
     * Mollie and PayPal: the most notifications of this connection that are verified per minute, 1 to 100000,
     * default 120; one more within the minute is answered {@code 503} at once. Keeps an anonymous caller from using up
     * the provider's rate limit of the credentials.
     */
    public int getNotificationMaxPerMinute() {
        return notificationMaxPerMinute;
    }

    public void setNotificationMaxPerMinute(int notificationMaxPerMinute) {
        this.notificationMaxPerMinute = notificationMaxPerMinute;
    }

    /** A copy of every setting (the list is copied into an unmodifiable list, the other fields are immutable values). */
    PaymentsConfig copy() {
        PaymentsConfig copy = new PaymentsConfig();
        copy.provider = provider;
        copy.environment = environment;
        copy.apiKey = apiKey;
        copy.merchantAccount = merchantAccount;
        copy.adyenUrlPrefix = adyenUrlPrefix;
        copy.hmacKey = hmacKey;
        copy.clientId = clientId;
        copy.clientSecret = clientSecret;
        copy.webhookId = webhookId;
        copy.notificationUrl = notificationUrl;
        copy.testBaseUrl = testBaseUrl;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.maxOperationDuration = maxOperationDuration;
        copy.maxResponseBytes = maxResponseBytes;
        copy.messageName = messageName;
        copy.correlationVariable = correlationVariable;
        copy.notificationMaxConcurrent = notificationMaxConcurrent;
        copy.notificationMaxPerMinute = notificationMaxPerMinute;
        if (allowedReturnUrls == null) {
            copy.allowedReturnUrls = null; // refused by validate
        } else {
            List<String> entries = new ArrayList<>();
            for (String entry : allowedReturnUrls) {
                entries.add(entry == null ? null : entry.strip());
            }
            copy.allowedReturnUrls = Collections.unmodifiableList(entries);
        }
        return copy;
    }

    /** The longest time an operation can take: at most {@code max-operation-duration}. */
    public Duration worstCaseOperation() {
        return maxOperationDuration;
    }

    /**
     * Whether the settings allow to verify notifications of this provider: the Adyen HMAC key, the PayPal webhook id
     * or, for Mollie, the {@code notification-url} (the webhook Mollie is told to call; its notifications are verified
     * by fetching the payment). Without it Mollie calls nobody, so an endpoint would only be an open door.
     */
    public boolean notificationsConfigured() {
        return switch (provider) {
            case ADYEN -> notBlank(hmacKey);
            case MOLLIE -> notBlank(notificationUrl);
            case PAYPAL -> notBlank(webhookId);
        };
    }

    /**
     * Checks the configuration.
     *
     * @param name the connection name, used in the messages
     * @throws PaymentsException for the first invalid value, naming the property and never a secret
     */
    public void validate(String name) {
        String where = "Payments connection '" + name + "': ";
        if (provider == null) {
            throw new PaymentsException(where + "provider is required (adyen, mollie or paypal)");
        }
        if (environment == null) {
            throw new PaymentsException(where + "environment must be TEST or LIVE");
        }
        switch (provider) {
            case ADYEN -> {
                secret(where, "api-key", apiKey);
                if (merchantAccount == null
                        || !MERCHANT.matcher(merchantAccount).matches()) {
                    throw new PaymentsException(
                            where + "merchant-account is required for adyen: 1 to 128 letters, digits, '_' or '-'");
                }
                if (environment == Environment.LIVE
                        && (adyenUrlPrefix == null
                                || !URL_PREFIX.matcher(adyenUrlPrefix).matches())) {
                    throw new PaymentsException(
                            where
                                    + "adyen-url-prefix is required for adyen in the LIVE environment: 1 to 64 letters or digits");
                }
                if (hmacKey != null
                        && !hmacKey.isBlank()
                        && !HEX_KEY.matcher(hmacKey).matches()) {
                    throw new PaymentsException(where + "hmac-key must be a hexadecimal string of 16 to 128 bytes");
                }
                if (environment == Environment.TEST && notBlank(adyenUrlPrefix)) {
                    throw new PaymentsException(where + "adyen-url-prefix is only used in the LIVE environment;"
                            + " remove it for TEST (a key and prefix of different environments must not be mixed)");
                }
                forbid(where, "adyen", "client-id", clientId, "client-secret", clientSecret, "webhook-id", webhookId);
                forbid(where, "adyen", "notification-url", notificationUrl);
            }
            case MOLLIE -> {
                secret(where, "api-key", apiKey);
                String expected = environment == Environment.LIVE ? "live_" : "test_";
                if (!apiKey.startsWith(expected)) {
                    // the key is not quoted
                    throw new PaymentsException(
                            where + "api-key of environment " + environment + " must start with '" + expected + "'");
                }
                forbid(
                        where,
                        "mollie",
                        "merchant-account",
                        merchantAccount,
                        "hmac-key",
                        hmacKey,
                        "client-id",
                        clientId);
                forbid(where, "mollie", "client-secret", clientSecret, "webhook-id", webhookId);
                forbid(where, "mollie", "adyen-url-prefix", adyenUrlPrefix);
                if (notBlank(notificationUrl)) {
                    notificationUrlCheck(where);
                }
            }
            case PAYPAL -> {
                secret(where, "client-id", clientId);
                secret(where, "client-secret", clientSecret);
                if (notBlank(webhookId) && !MERCHANT.matcher(webhookId).matches()) {
                    throw new PaymentsException(where + "webhook-id must be 1 to 128 letters, digits, '_' or '-'");
                }
                forbid(where, "paypal", "api-key", apiKey, "merchant-account", merchantAccount, "hmac-key", hmacKey);
                forbid(where, "paypal", "adyen-url-prefix", adyenUrlPrefix, "notification-url", notificationUrl);
            }
        }
        baseUri(where);
        positive(where, "connect-timeout", connectTimeout);
        positive(where, "request-timeout", requestTimeout);
        positive(where, "retry-delay", retryDelay);
        positive(where, "max-retry-wait", maxRetryWait);
        atMost(where, "connect-timeout", connectTimeout, MAX_CONNECT_TIMEOUT);
        atMost(where, "retry-delay", retryDelay, MAX_RETRY_DELAY);
        atMost(where, "max-retry-wait", maxRetryWait, MAX_RETRY_WAIT);
        if (retryDelay.compareTo(maxRetryWait) > 0) {
            throw new PaymentsException(where + "retry-delay must not exceed max-retry-wait: the first back-off would"
                    + " always be refused, so no retry would ever happen; retry-delay was " + retryDelay
                    + ", max-retry-wait " + maxRetryWait);
        }
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new PaymentsException(
                    where + "max-call-duration must be at least request-timeout, was " + maxCallDuration);
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new PaymentsException(where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        }
        if (maxOperationDuration == null || maxOperationDuration.compareTo(maxCallDuration) < 0) {
            throw new PaymentsException(
                    where + "max-operation-duration must be at least max-call-duration, was " + maxOperationDuration);
        }
        if (maxOperationDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new PaymentsException(
                    where + "max-operation-duration must not exceed PT1H, was " + maxOperationDuration);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new PaymentsException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        if (maxResponseBytes < 1 || maxResponseBytes > MAX_RESPONSE_BYTES_LIMIT) {
            throw new PaymentsException(where + "max-response-bytes must be between 1 and " + MAX_RESPONSE_BYTES_LIMIT
                    + ", was " + maxResponseBytes);
        }
        if (notificationMaxConcurrent < 1 || notificationMaxConcurrent > 64) {
            throw new PaymentsException(
                    where + "notification-max-concurrent must be between 1 and 64, was " + notificationMaxConcurrent);
        }
        if (notificationMaxPerMinute < 1 || notificationMaxPerMinute > 100_000) {
            throw new PaymentsException(where + "notification-max-per-minute must be between 1 and 100000, was "
                    + notificationMaxPerMinute);
        }
        if (messageName == null || !NAME.matcher(messageName).matches()) {
            throw new PaymentsException(where + "message-name must be 1 to 128 characters: a letter, then letters,"
                    + " digits, '_', '.' or '-'");
        }
        if (correlationVariable == null || !NAME.matcher(correlationVariable).matches()) {
            throw new PaymentsException(where + "correlation-variable must be a variable name of 1 to 128 characters:"
                    + " a letter, then letters, digits, '_', '.' or '-'");
        }
        if (allowedReturnUrls == null) {
            throw new PaymentsException(where + "allowed-return-urls must be a list (empty refuses every return URL)");
        }
        for (int i = 0; i < allowedReturnUrls.size(); i++) {
            String problem = Redirects.entryProblem(allowedReturnUrls.get(i));
            if (problem != null) {
                // the entry is not quoted: its authority could hold a credential
                throw new PaymentsException(where + "allowed-return-urls[" + i + "] " + problem);
            }
        }
    }

    /**
     * The base URI of the provider's API without a trailing slash: host and version path, or the loopback test
     * override with the same version path.
     */
    public URI baseUri(String where) {
        String path = switch (provider) {
            case ADYEN -> environment == Environment.LIVE ? "/checkout/v71" : "/v71";
            case MOLLIE -> "/v2";
            case PAYPAL -> "";
        };
        if (testBaseUrl == null || testBaseUrl.isBlank()) {
            String host = switch (provider) {
                case ADYEN ->
                    environment == Environment.LIVE
                            ? "https://" + adyenUrlPrefix + "-checkout-live.adyenpayments.com"
                            : "https://checkout-test.adyen.com";
                case MOLLIE -> "https://api.mollie.com";
                case PAYPAL ->
                    environment == Environment.LIVE ? "https://api-m.paypal.com" : "https://api-m.sandbox.paypal.com";
            };
            return URI.create(host + path);
        }
        URI uri;
        try {
            uri = new URI(testBaseUrl.strip());
        } catch (URISyntaxException e) {
            throw new PaymentsException(where + "test-base-url is not a valid URL");
        }
        String scheme = uri.getScheme();
        if (uri.getHost() == null || scheme == null) {
            // the value is not quoted: an unparsable authority can hold a credential
            throw new PaymentsException(where + "test-base-url must be an absolute http(s) URL with a host");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new PaymentsException(where + "test-base-url must not contain credentials, a query or a fragment");
        }
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new PaymentsException(where + "test-base-url must use http or https");
        }
        if (!loopback(uri.getHost())) {
            throw new PaymentsException(where + "test-base-url must point to a loopback host: the provider's host is"
                    + " fixed, so that a secret never goes to another one");
        }
        String text = uri.toString();
        while (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return URI.create(text + path);
    }

    private void notificationUrlCheck(String where) {
        URI uri;
        try {
            uri = new URI(notificationUrl.strip());
        } catch (URISyntaxException e) {
            throw new PaymentsException(where + "notification-url is not a valid URL");
        }
        String scheme = uri.getScheme();
        boolean https = "https".equalsIgnoreCase(scheme);
        boolean loopbackHttp =
                "http".equalsIgnoreCase(scheme) && uri.getHost() != null && Redirects.loopbackName(uri.getHost());
        if (uri.getHost() == null || !(https || loopbackHttp)) {
            // the value is not quoted: an unparsable authority can hold a credential
            throw new PaymentsException(where
                    + "notification-url must be an absolute https URL with a host (http only for a loopback host)");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new PaymentsException(where + "notification-url must not contain credentials, a query or a fragment");
        }
    }

    /**
     * Whether {@code host} is loopback: a loopback IP literal, or {@code localhost} when every address it resolves to
     * is a loopback address (a hosts file entry could point the name elsewhere). Other names are never resolved.
     */
    private static boolean loopback(String host) {
        if (host.equalsIgnoreCase("localhost")) {
            try {
                InetAddress[] addresses = InetAddress.getAllByName(host);
                for (InetAddress address : addresses) {
                    if (!address.isLoopbackAddress()) {
                        return false;
                    }
                }
                return addresses.length > 0;
            } catch (UnknownHostException e) {
                return false;
            }
        }
        return Redirects.loopbackLiteral(host);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** Fails when a setting of another provider is set; {@code pairs} are property name and value alternating. */
    private static void forbid(String where, String provider, String... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            if (notBlank(pairs[i + 1])) {
                throw new PaymentsException(where + pairs[i] + " does not belong to provider " + provider);
            }
        }
    }

    private static void secret(String where, String property, String value) {
        if (value == null || value.isBlank()) {
            throw new PaymentsException(where + property + " is required");
        }
        if (!SECRET.matcher(value).matches()) {
            // the value is not quoted
            throw new PaymentsException(
                    where + property + " must be 1 to 512 printable ASCII characters without whitespace");
        }
    }

    private static void atMost(String where, String property, Duration value, Duration limit) {
        if (value.compareTo(limit) > 0) {
            throw new PaymentsException(where + property + " must not exceed " + limit + ", was " + value);
        }
    }

    private static void positive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new PaymentsException(where + property + " must be a positive duration, was " + value);
        }
    }

    @Override
    public String toString() {
        return "PaymentsConfig[provider=" + provider + ", environment=" + environment + ", testBaseUrl="
                + printableBaseUrl(testBaseUrl) + ", secrets=***]";
    }

    /**
     * The test base URL as scheme, host, port and path only: {@code toString()} may run before {@link #validate}
     * refuses a URL with credentials, so user info, query and fragment are never printed, and an unparsable value
     * (whose authority could hold a credential) is not printed at all.
     */
    private static String printableBaseUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = new URI(url.strip());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return "(not an absolute URL)";
            }
            return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), uri.getPath(), null, null).toString();
        } catch (URISyntaxException e) {
            return "(not a valid URL)";
        }
    }
}
