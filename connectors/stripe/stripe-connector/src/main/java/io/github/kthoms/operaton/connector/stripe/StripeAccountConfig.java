/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import io.github.kthoms.operaton.connector.stripe.internal.RedirectUrls;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Configuration of one Stripe account: the API key and how to call Stripe with it. Validated when the
 * account registry is built, so an invalid configuration stops the engine at startup. The API key is never
 * part of {@link #toString()} or of an exception message.
 *
 * <p>Plain bean (getters and setters) so it binds from Spring Boot properties and from an engine plugin
 * configuration. Not thread-safe to change. The registry validates and keeps a {@link #copy() copy}, so a
 * later change of the bean (a setter call, a property refresh) never reaches a running client.
 */
public class StripeAccountConfig {

    private static final Pattern API_KEY = Pattern.compile("(sk|rk)_(test|live)_[A-Za-z0-9]{3,}");
    private static final Pattern API_VERSION = Pattern.compile("\\d{4}-\\d{2}-\\d{2}(\\.[a-z0-9_]+)?");
    private static final Pattern CONNECTED_ACCOUNT = Pattern.compile("acct_[A-Za-z0-9]{3,}");

    /** The production endpoint. */
    public static final String DEFAULT_BASE_URL = "https://api.stripe.com";

    /** Largest accepted {@code max-response-bytes}: 64 MiB. */
    public static final long MAX_RESPONSE_BYTES_LIMIT = 64L * 1024 * 1024;

    /**
     * The Stripe fields that send money to another account, take a fee for one or move money back from one, on the
     * endpoints this connector calls (form names, at any nesting level, such as {@code transfer_data} and {@code
     * payment_intent_data[transfer_data]}). They are refused in the free-form {@code parameters} of every action
     * unless {@link #setAllowedRoutingParameters allowed-routing-parameters} lists them, so that a process variable
     * can never choose where money goes. Sources: the API reference of <a
     * href="https://docs.stripe.com/api/payment_intents/create">PaymentIntent create</a> ({@code
     * application_fee_amount}, {@code on_behalf_of}, {@code transfer_data}, {@code transfer_group}), <a
     * href="https://docs.stripe.com/api/checkout/sessions/create">Checkout Session create</a> (the same under {@code
     * payment_intent_data}, {@code application_fee_percent}, {@code on_behalf_of} and {@code transfer_data} under
     * {@code subscription_data}, {@code on_behalf_of} under {@code setup_intent_data}; the
     * connected accounts named by {@code issuer} under {@code invoice_creation.invoice_data} and {@code
     * subscription_data.invoice_settings}, and by {@code automatic_tax.liability}), <a
     * href="https://docs.stripe.com/api/refunds/create">Refund create</a> ({@code refund_application_fee}, {@code
     * reverse_transfer}) and the legacy {@code destination} of charges and payouts.
     */
    public static final Set<String> ROUTING_PARAMETERS = Set.of(
            "destination",
            "transfer_data",
            "on_behalf_of",
            "application_fee_amount",
            "application_fee_percent",
            "transfer_group",
            "refund_application_fee",
            "reverse_transfer",
            "issuer",
            "liability");

    /**
     * The Stripe fields that name a page the customer's browser is sent to (form names, at any nesting level). Their
     * value, set through a named parameter or through {@code parameters}, must lie under one of the account's {@link
     * #setAllowedRedirectUrls allowed-redirect-urls}.
     */
    public static final Set<String> REDIRECT_PARAMETERS =
            Set.of("success_url", "cancel_url", "return_url", "refresh_url");

    private String apiKey;
    private String baseUrl = DEFAULT_BASE_URL;
    private String apiVersion;
    private String stripeAccount;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(5);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private long maxResponseBytes = 1024 * 1024;
    private List<String> allowedRoutingParameters = List.of();
    private List<String> allowedRedirectUrls = List.of();

    /** The secret ({@code sk_...}) or restricted ({@code rk_...}) API key. Required; never logged. */
    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    /**
     * Base URL of the Stripe API, default {@value #DEFAULT_BASE_URL}. Plain {@code http} is accepted only for
     * a loopback host, for a local stripe-mock or an HTTP proxy that adds TLS.
     */
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    /**
     * The API version to send as {@code Stripe-Version}, for example {@code 2025-06-30.basil}. Optional: without
     * it Stripe uses the default API version of the account.
     */
    public String getApiVersion() {
        return apiVersion;
    }

    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    /**
     * The connected account ({@code acct_...}) to act for, sent as {@code Stripe-Account}. Optional, for Stripe
     * Connect platforms.
     */
    public String getStripeAccount() {
        return stripeAccount;
    }

    public void setStripeAccount(String stripeAccount) {
        this.stripeAccount = stripeAccount;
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

    /** Retries after a throttled (429), conflicting (409), failed (5xx) or interrupted attempt, 0 to 10, default 2. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** First wait before a retry when Stripe names none; doubled for every further retry. Default 500 ms. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /** Longest single wait before a retry; a longer wait (also one Stripe asks for) ends the retries. Default 5 seconds. */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest one call may take across all its attempts, including the waits between them: no retry starts
     * when it could not finish inside it (the wait plus one {@code request-timeout} must still fit). At least
     * {@code request-timeout}, at most 1 hour; default 2 minutes.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /** Largest response body read, in bytes; a larger body fails the call. Default 1 MiB, at most 64 MiB. */
    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(long maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    /**
     * The {@link #ROUTING_PARAMETERS money-routing fields} the free-form {@code parameters} may set on this account,
     * default none. Configuration only: no process variable can widen it.
     */
    public List<String> getAllowedRoutingParameters() {
        return allowedRoutingParameters;
    }

    public void setAllowedRoutingParameters(List<String> allowedRoutingParameters) {
        this.allowedRoutingParameters = allowedRoutingParameters == null
                ? null
                : Collections.unmodifiableList(new ArrayList<>(allowedRoutingParameters));
    }

    /**
     * The https URL prefixes ({@code https://shop.example.com/checkout}) a redirect URL ({@code successUrl}, {@code
     * cancelUrl}, {@code returnUrl}, or a {@link #REDIRECT_PARAMETERS redirect field} in {@code parameters}) must lie
     * under, compared by scheme, host, port and path prefix at a {@code /} boundary; default none, so every redirect
     * URL is refused until an operator lists its site. Configuration only: no process variable can widen it.
     */
    public List<String> getAllowedRedirectUrls() {
        return allowedRedirectUrls;
    }

    public void setAllowedRedirectUrls(List<String> allowedRedirectUrls) {
        this.allowedRedirectUrls =
                allowedRedirectUrls == null ? null : Collections.unmodifiableList(new ArrayList<>(allowedRedirectUrls));
    }

    /**
     * A copy of every setting. {@link StripeAccountRegistry} validates and keeps a copy, so a later change of
     * the bound bean can never bypass {@link #validate(String)}. All fields are immutable values, so a
     * field-wise copy is a deep copy.
     */
    StripeAccountConfig copy() {
        StripeAccountConfig copy = new StripeAccountConfig();
        copy.apiKey = apiKey;
        copy.baseUrl = baseUrl;
        copy.apiVersion = apiVersion;
        copy.stripeAccount = stripeAccount;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.maxResponseBytes = maxResponseBytes;
        copy.allowedRoutingParameters = allowedRoutingParameters;
        copy.allowedRedirectUrls = allowedRedirectUrls;
        return copy;
    }

    /**
     * The longest time a call can take: every attempt at its full request timeout plus every wait at its
     * longest, at most {@code max-call-duration}.
     */
    public Duration worstCaseCall() {
        Duration formula = requestTimeout.multipliedBy(maxRetries + 1L).plus(maxRetryWait.multipliedBy(maxRetries));
        return formula.compareTo(maxCallDuration) < 0 ? formula : maxCallDuration;
    }

    /**
     * Checks the configuration.
     *
     * @param name the account name, used in the messages
     * @throws StripeException for the first invalid value, naming the property and never the API key
     */
    public void validate(String name) {
        String where = "Stripe account '" + name + "': ";
        if (apiKey == null || apiKey.isBlank()) {
            throw new StripeException(where + "api-key is required (a secret key sk_... or restricted key rk_...)");
        }
        if (!API_KEY.matcher(apiKey).matches()) {
            throw new StripeException(
                    where + "api-key is not a secret or restricted key: it must look like sk_test_..., "
                            + "sk_live_..., rk_test_... or rk_live_... (publishable keys pk_... cannot call the API)");
        }
        baseUri(where);
        if (apiVersion != null
                && !apiVersion.isBlank()
                && !API_VERSION.matcher(apiVersion).matches()) {
            throw new StripeException(where + "api-version must look like 2025-06-30 or 2025-06-30.basil");
        }
        if (stripeAccount != null
                && !stripeAccount.isBlank()
                && !CONNECTED_ACCOUNT.matcher(stripeAccount).matches()) {
            throw new StripeException(where + "stripe-account must be a connected account id acct_...");
        }
        positive(where, "connect-timeout", connectTimeout);
        positive(where, "request-timeout", requestTimeout);
        positive(where, "retry-delay", retryDelay);
        positive(where, "max-retry-wait", maxRetryWait);
        if (maxCallDuration == null || maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new StripeException(
                    where + "max-call-duration must be at least request-timeout, was " + maxCallDuration);
        }
        if (maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new StripeException(where + "max-call-duration must not exceed PT1H, was " + maxCallDuration);
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new StripeException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
        if (maxResponseBytes < 1 || maxResponseBytes > MAX_RESPONSE_BYTES_LIMIT) {
            throw new StripeException(where + "max-response-bytes must be between 1 and " + MAX_RESPONSE_BYTES_LIMIT
                    + ", was " + maxResponseBytes);
        }
        if (allowedRoutingParameters == null) {
            throw new StripeException(where + "allowed-routing-parameters must not be null; leave it unset for none");
        }
        for (String allowed : allowedRoutingParameters) {
            if (allowed == null) {
                throw new StripeException(where + "allowed-routing-parameters must not contain an empty entry");
            }
            if (!ROUTING_PARAMETERS.contains(allowed)) {
                // the entry is not quoted, like every other text value of the configuration
                throw new StripeException(where + "allowed-routing-parameters lists a name that is not one of "
                        + new TreeSet<>(ROUTING_PARAMETERS));
            }
        }
        if (allowedRedirectUrls == null) {
            throw new StripeException(where + "allowed-redirect-urls must not be null; leave it unset for none");
        }
        for (int i = 0; i < allowedRedirectUrls.size(); i++) {
            if (allowedRedirectUrls.get(i) == null) {
                throw new StripeException(where + "allowed-redirect-urls[" + i + "] must not be empty");
            }
            if (!RedirectUrls.isValidPrefix(allowedRedirectUrls.get(i))) {
                throw new StripeException(where + "allowed-redirect-urls[" + i + "] must be an https URL with a plain"
                        + " host name and without user info, query or fragment");
            }
        }
    }

    /** The validated base URI without a trailing slash. */
    URI baseUri(String where) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new StripeException(where + "base-url must not be blank");
        }
        URI uri;
        try {
            uri = new URI(baseUrl.strip());
        } catch (URISyntaxException e) {
            throw new StripeException(where + "base-url is not a valid URL", e);
        }
        String scheme = uri.getScheme();
        if (uri.getHost() == null || scheme == null) {
            // the value is not quoted: an unparsable authority can hold a credential
            throw new StripeException(where + "base-url must be an absolute http(s) URL with a host");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new StripeException(where + "base-url must not contain credentials, a query or a fragment");
        }
        if ("https".equalsIgnoreCase(scheme)) {
            return trimmed(uri);
        }
        if ("http".equalsIgnoreCase(scheme)) {
            if (!loopback(uri.getHost())) {
                throw new StripeException(where + "base-url uses plain http: the API key would cross "
                        + "the network unencrypted; use https (http is accepted for loopback hosts only)");
            }
            return trimmed(uri);
        }
        throw new StripeException(where + "base-url must use https (or http for a loopback host)");
    }

    private static URI trimmed(URI uri) {
        String text = uri.toString();
        while (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return URI.create(text);
    }

    private static boolean loopback(String host) {
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }
        String literal = host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
        if (!literal.matches("[0-9.]+") && !literal.contains(":")) {
            return false; // a name other than localhost is never resolved here: it is not loopback
        }
        try {
            return InetAddress.getByName(literal).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static void positive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new StripeException(where + property + " must be a positive duration, was " + value);
        }
    }

    @Override
    public String toString() {
        return "StripeAccountConfig[baseUrl=" + baseUrl + ", apiVersion=" + apiVersion + ", stripeAccount="
                + stripeAccount + ", allowedRoutingParameters=" + allowedRoutingParameters + ", allowedRedirectUrls="
                + allowedRedirectUrls + ", apiKey=***]";
    }
}
