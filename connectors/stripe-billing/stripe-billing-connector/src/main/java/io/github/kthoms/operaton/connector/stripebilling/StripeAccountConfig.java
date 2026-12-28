/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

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
     * The Stripe fields that send money to another account, take a fee for one or name the connected account that
     * carries the liability, on the endpoints this connector calls (form names, at any nesting level and in any letter
     * case, such as {@code transfer_data} and {@code transfer_data[destination]}). They are refused in the free-form
     * {@code parameters} and inside the named structured parameters ({@code items}) of every action unless {@link
     * #setAllowedRoutingParameters allowed-routing-parameters} lists them, so that a process variable can never choose
     * where money goes. Sources: the API reference of <a href="https://docs.stripe.com/api/subscriptions/create">
     * Subscription create</a> and <a href="https://docs.stripe.com/api/subscriptions/update">update</a> ({@code
     * application_fee_percent}, {@code on_behalf_of}, {@code transfer_data} with {@code destination} and {@code
     * amount_percent}, {@code invoice_settings[issuer]}, {@code automatic_tax[liability]}), <a
     * href="https://docs.stripe.com/api/payment_intents/capture">PaymentIntent capture</a> ({@code
     * application_fee_amount}, {@code transfer_data[amount]}), {@code transfer_group} of PaymentIntent and the {@code
     * destination} and {@code payout_method} (a v2 FinancialAccount to send the funds to) of <a
     * href="https://docs.stripe.com/api/payouts/create">Payout create</a>. The payout {@code
     * destination} is the bank account or card the payout goes to, not another Stripe account, but it chooses where
     * the money lands, so it counts as routing here (best guess: it needs {@code allowed-routing-parameters:
     * destination}; without it Stripe pays out to the default external account).
     */
    public static final Set<String> ROUTING_PARAMETERS = Set.of(
            "destination",
            "transfer_data",
            "on_behalf_of",
            "application_fee_amount",
            "application_fee_percent",
            "transfer_group",
            "issuer",
            "liability",
            "payout_method");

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
    private boolean payoutsEnabled;
    private Long maxPayoutAmount;
    private List<String> allowedRoutingParameters = List.of();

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
     * Whether {@code stripe-billing-payout-create} may run on this account, default {@code false}: a payout moves
     * money out of the Stripe balance, so an operator switches it on per account.
     */
    public boolean isPayoutsEnabled() {
        return payoutsEnabled;
    }

    public void setPayoutsEnabled(boolean payoutsEnabled) {
        this.payoutsEnabled = payoutsEnabled;
    }

    /**
     * The largest payout {@code amount} in the smallest currency unit (the same unit as the parameter), any
     * currency. Optional: unset means no cap of the connector (Stripe's balance still limits it). A payout above it
     * fails before any request.
     */
    public Long getMaxPayoutAmount() {
        return maxPayoutAmount;
    }

    public void setMaxPayoutAmount(Long maxPayoutAmount) {
        this.maxPayoutAmount = maxPayoutAmount;
    }

    /**
     * The {@link #ROUTING_PARAMETERS money-routing fields} the free-form {@code parameters} may set on this account,
     * default none.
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
        copy.payoutsEnabled = payoutsEnabled;
        copy.maxPayoutAmount = maxPayoutAmount;
        copy.allowedRoutingParameters = allowedRoutingParameters;
        return copy;
    }

    /**
     * The longest time a connector call can take, at most {@code max-call-duration}. One request takes at most
     * every attempt at its full request timeout plus every wait at its longest. A call sends two requests at most
     * (a cancel now sends a {@code DELETE} and, when that is refused, a confirming {@code GET}; every other
     * operation sends one), so this is twice that, capped by {@code max-call-duration}, which the requests of
     * one call share.
     */
    public Duration worstCaseCall() {
        Duration oneRequest = requestTimeout.multipliedBy(maxRetries + 1L).plus(maxRetryWait.multipliedBy(maxRetries));
        Duration twoRequests = oneRequest.multipliedBy(2);
        return twoRequests.compareTo(maxCallDuration) < 0 ? twoRequests : maxCallDuration;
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
            // the value is not quoted: a key put into the wrong property would end up in the startup log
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
        if (maxPayoutAmount != null && maxPayoutAmount <= 0) {
            throw new StripeException(where + "max-payout-amount must be greater than zero (smallest currency unit),"
                    + " was " + maxPayoutAmount);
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
        // texts are shown only in their valid shape: an unvalidated value could be a misplaced API key
        return "StripeAccountConfig[baseUrl=" + shown(baseUrl, null) + ", apiVersion=" + shown(apiVersion, API_VERSION)
                + ", stripeAccount=" + shown(stripeAccount, CONNECTED_ACCOUNT) + ", payoutsEnabled=" + payoutsEnabled
                + ", maxPayoutAmount=" + maxPayoutAmount + ", allowedRoutingParameters=" + allowedRoutingParameters
                + ", apiKey=***]";
    }

    private String shown(String value, Pattern shape) {
        if (value == null) {
            return null;
        }
        if (shape == null) {
            try {
                return baseUri("").toString();
            } catch (StripeException e) {
                return "<invalid>";
            }
        }
        return shape.matcher(value).matches() ? value : "<invalid>";
    }
}
