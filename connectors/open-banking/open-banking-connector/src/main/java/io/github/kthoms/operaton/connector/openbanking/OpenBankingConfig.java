/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import io.github.kthoms.operaton.connector.openbanking.internal.Redirects;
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
 * Configuration of one named connection: which provider, its credentials and how to call it. Validated when the
 * registry is built, so an invalid configuration stops the engine at startup. The secrets are never part of
 * {@link #toString()} or of an exception message.
 *
 * <p>The host is fixed per provider ({@value #GOCARDLESS_HOST}, {@value #TINK_HOST}); {@code test-base-url}
 * replaces it for tests against a local stub and accepts a loopback address only.
 *
 * <p>Plain bean (getters and setters) so it binds from Spring Boot properties and from an engine plugin
 * configuration. Not thread-safe to change. The registry validates and keeps a {@link #copy() copy}, so a later
 * change of the bean never reaches a running client.
 */
public class OpenBankingConfig {

    /** The banking data providers. */
    public enum Provider {
        /** GoCardless Bank Account Data (formerly Nordigen). */
        GOCARDLESS,
        /** Tink. */
        TINK
    }

    /** The fixed host of GoCardless Bank Account Data. */
    public static final String GOCARDLESS_HOST = "https://bankaccountdata.gocardless.com";

    /** The fixed host of the Tink API. */
    public static final String TINK_HOST = "https://api.tink.com";

    /** Largest accepted {@code max-response-bytes}: 64 MiB. */
    public static final long MAX_RESPONSE_BYTES_LIMIT = 64L * 1024 * 1024;

    private static final Pattern MARKET = Pattern.compile("[A-Z]{2}");
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2}_[A-Z]{2}");
    private static final Pattern SECRET = Pattern.compile("[\\x21-\\x7E]{1,512}");

    private Provider provider;
    private String secretId;
    private String secretKey;
    private String clientId;
    private String clientSecret;
    private String market;
    private String locale = "en_US";
    private String testBaseUrl;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(5);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private Duration maxOperationDuration = Duration.ofMinutes(5);
    private long maxResponseBytes = 8L * 1024 * 1024;
    private int maxTransactions = 1000;
    private int maxListPages = 20;
    private List<String> allowedRedirectUrls = new ArrayList<>();

    /** The provider of this connection. Required. */
    public Provider getProvider() {
        return provider;
    }

    public void setProvider(Provider provider) {
        this.provider = provider;
    }

    /** GoCardless: the secret id of the user secret. Required for {@code gocardless}; never logged. */
    public String getSecretId() {
        return secretId;
    }

    public void setSecretId(String secretId) {
        this.secretId = secretId;
    }

    /** GoCardless: the secret key of the user secret. Required for {@code gocardless}; never logged. */
    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    /** Tink: the client id of the app. Required for {@code tink}. */
    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    /** Tink: the client secret of the app. Required for {@code tink}; never logged. */
    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = clientSecret;
    }

    /** Tink: the market (ISO 3166 country code, such as {@code DE}) Tink Link lists banks for. Required for {@code tink}. */
    public String getMarket() {
        return market;
    }

    public void setMarket(String market) {
        this.market = market;
    }

    /** Tink: the locale of Tink Link's texts, default {@code en_US}. */
    public String getLocale() {
        return locale;
    }

    public void setLocale(String locale) {
        this.locale = locale;
    }

    /**
     * For tests only: replaces the provider's host, for a local stub. Accepted for a loopback host only
     * ({@code http} or {@code https}); there is no other way to point a connection at a different host.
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
     * The longest one HTTP call may take across all its attempts, including the waits between them (the token
     * calls too). At least {@code request-timeout}, at most 1 hour; default 2 minutes.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * The longest one operation may take across all the HTTP calls it makes (token, consent lookups, pages).
     * At least {@code max-call-duration}, at most 1 hour; default 5 minutes.
     */
    public Duration getMaxOperationDuration() {
        return maxOperationDuration;
    }

    public void setMaxOperationDuration(Duration maxOperationDuration) {
        this.maxOperationDuration = maxOperationDuration;
    }

    /** Largest response body read, in bytes; a larger body fails the call. Default 8 MiB, at most 64 MiB. */
    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(long maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    /** Most transactions one read returns, 1 to 10000, default 1000; more fail the call unless the call allows truncation. */
    public int getMaxTransactions() {
        return maxTransactions;
    }

    public void setMaxTransactions(int maxTransactions) {
        this.maxTransactions = maxTransactions;
    }

    /**
     * GoCardless: most pages of 100 requisitions scanned to find the requisition of an earlier attempt of the same
     * job, 1 to 100, default 20. More requisitions than that fail the creation instead of risking a duplicate.
     */
    public int getMaxListPages() {
        return maxListPages;
    }

    public void setMaxListPages(int maxListPages) {
        this.maxListPages = maxListPages;
    }

    /**
     * The addresses the bank may send the end user back to after a consent: absolute {@code https} URLs ({@code http}
     * only for a loopback host) without credentials, query or fragment, each naming a scheme, host, port and path
     * prefix (see {@code README.md}, "Redirect allow-list"). A {@code redirect} that matches none fails the call, and
     * so does every consent creation and renewal while the list is empty; the data operations do not need it.
     */
    public List<String> getAllowedRedirectUrls() {
        return allowedRedirectUrls;
    }

    public void setAllowedRedirectUrls(List<String> allowedRedirectUrls) {
        this.allowedRedirectUrls = allowedRedirectUrls;
    }

    /** A copy of every setting (the redirect list is copied into an unmodifiable list, the other fields are immutable values). */
    OpenBankingConfig copy() {
        OpenBankingConfig copy = new OpenBankingConfig();
        copy.provider = provider;
        copy.secretId = secretId;
        copy.secretKey = secretKey;
        copy.clientId = clientId;
        copy.clientSecret = clientSecret;
        copy.market = market;
        copy.locale = locale;
        copy.testBaseUrl = testBaseUrl;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.maxOperationDuration = maxOperationDuration;
        copy.maxResponseBytes = maxResponseBytes;
        copy.maxTransactions = maxTransactions;
        copy.maxListPages = maxListPages;
        if (allowedRedirectUrls == null) {
            copy.allowedRedirectUrls = null; // refused by validate
        } else {
            List<String> entries = new ArrayList<>();
            for (String entry : allowedRedirectUrls) {
                entries.add(entry == null ? null : entry.strip());
            }
            copy.allowedRedirectUrls = Collections.unmodifiableList(entries);
        }
        return copy;
    }

    /** The longest time an operation can take: at most {@code max-operation-duration}. */
    public Duration worstCaseOperation() {
        return maxOperationDuration;
    }

    /**
     * Checks the configuration.
     *
     * @param name the connection name, used in the messages
     * @throws OpenBankingException for the first invalid value, naming the property and never a secret
     */
    public void validate(String name) {
        String where = "Open Banking connection '" + name + "': ";
        if (provider == null) {
            throw new OpenBankingException(where + "provider is required (gocardless or tink)");
        }
        if (provider == Provider.GOCARDLESS) {
            secret(where, "secret-id", secretId);
            secret(where, "secret-key", secretKey);
            if (notBlank(clientId) || notBlank(clientSecret) || notBlank(market)) {
                throw new OpenBankingException(
                        where + "client-id, client-secret and market belong to provider tink, not gocardless");
            }
        } else {
            secret(where, "client-id", clientId);
            secret(where, "client-secret", clientSecret);
            if (notBlank(secretId) || notBlank(secretKey)) {
                throw new OpenBankingException(
                        where + "secret-id and secret-key belong to provider gocardless, not tink");
            }
            if (market == null || !MARKET.matcher(market).matches()) {
                throw new OpenBankingException(
                        where + "market is required for tink: a two-letter upper case country code such as DE");
            }
            if (locale == null || !LOCALE.matcher(locale).matches()) {
                throw new OpenBankingException(where + "locale must look like en_US, was '" + locale + "'");
            }
        }
        baseUri(where);
        positive(where, "connect-timeout", connectTimeout);
        positive(where, "request-timeout", requestTimeout);
        positive(where, "retry-delay", retryDelay);
        positive(where, "max-retry-wait", maxRetryWait);
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new OpenBankingException(
                    where + "max-call-duration must be at least request-timeout, was " + maxCallDuration);
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new OpenBankingException(where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        }
        if (maxOperationDuration == null || maxOperationDuration.compareTo(maxCallDuration) < 0) {
            throw new OpenBankingException(
                    where + "max-operation-duration must be at least max-call-duration, was " + maxOperationDuration);
        }
        if (maxOperationDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new OpenBankingException(
                    where + "max-operation-duration must not exceed PT1H, was " + maxOperationDuration);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new OpenBankingException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        if (maxResponseBytes < 1 || maxResponseBytes > MAX_RESPONSE_BYTES_LIMIT) {
            throw new OpenBankingException(where + "max-response-bytes must be between 1 and "
                    + MAX_RESPONSE_BYTES_LIMIT + ", was " + maxResponseBytes);
        }
        if (maxTransactions < 1 || maxTransactions > 10_000) {
            throw new OpenBankingException(
                    where + "max-transactions must be between 1 and 10000, was " + maxTransactions);
        }
        if (maxListPages < 1 || maxListPages > 100) {
            throw new OpenBankingException(where + "max-list-pages must be between 1 and 100, was " + maxListPages);
        }
        if (allowedRedirectUrls == null) {
            throw new OpenBankingException(
                    where + "allowed-redirect-urls must be a list (empty refuses every redirect)");
        }
        for (int i = 0; i < allowedRedirectUrls.size(); i++) {
            String problem = Redirects.entryProblem(allowedRedirectUrls.get(i));
            if (problem != null) {
                // the entry is not quoted: its authority could hold a credential
                throw new OpenBankingException(where + "allowed-redirect-urls[" + i + "] " + problem);
            }
        }
    }

    /** The base URI without a trailing slash: the provider's host, or the loopback test override. */
    public URI baseUri(String where) {
        if (testBaseUrl == null || testBaseUrl.isBlank()) {
            return URI.create(provider == Provider.TINK ? TINK_HOST : GOCARDLESS_HOST);
        }
        URI uri;
        try {
            uri = new URI(testBaseUrl.strip());
        } catch (URISyntaxException e) {
            throw new OpenBankingException(where + "test-base-url is not a valid URL", e);
        }
        String scheme = uri.getScheme();
        if (uri.getHost() == null || scheme == null) {
            // the value is not quoted: an unparsable authority can hold a credential
            throw new OpenBankingException(where + "test-base-url must be an absolute http(s) URL with a host");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new OpenBankingException(where + "test-base-url must not contain credentials, a query or a fragment");
        }
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new OpenBankingException(where + "test-base-url must use http or https");
        }
        if (!loopback(uri.getHost())) {
            throw new OpenBankingException(where + "test-base-url must point to a loopback host: the provider's host is"
                    + " fixed, so that a secret never goes to another one");
        }
        String text = uri.toString();
        while (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return URI.create(text);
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

    private static void secret(String where, String property, String value) {
        if (value == null || value.isBlank()) {
            throw new OpenBankingException(where + property + " is required");
        }
        if (!SECRET.matcher(value).matches()) {
            // the value is not quoted
            throw new OpenBankingException(
                    where + property + " must be 1 to 512 printable ASCII characters without whitespace");
        }
    }

    private static void positive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new OpenBankingException(where + property + " must be a positive duration, was " + value);
        }
    }

    @Override
    public String toString() {
        return "OpenBankingConfig[provider=" + provider + ", market=" + market + ", testBaseUrl="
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
