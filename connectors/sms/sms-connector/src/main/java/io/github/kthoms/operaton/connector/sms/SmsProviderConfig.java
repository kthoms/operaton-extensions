/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The configuration of one named SMS provider account. A mutable bean for property binding (Spring,
 * {@code operaton.cfg.xml}); {@link SmsProviderRegistry} validates it and reads it once at startup.
 * Which properties apply depends on {@link #getProvider()}; see the README's Configuration section.
 */
public class SmsProviderConfig {

    /** The provider ids. */
    public static final String TWILIO = "twilio";

    public static final String VONAGE = "vonage";
    public static final String HTTP = "http";

    /** The Vonage signature methods ({@code md5hash} is a plain MD5 hash, the others are HMACs). */
    public static final Set<String> VONAGE_SIGNATURE_METHODS = Set.of("md5hash", "md5", "sha1", "sha256", "sha512");

    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Pattern ACCOUNT_SID = Pattern.compile("AC[0-9a-fA-F]{32}");
    private static final Pattern MESSAGING_SERVICE_SID = Pattern.compile("MG[0-9a-fA-F]{32}");

    private String provider;
    private URI baseUrl;
    private URI url;
    private String from;
    private String accountSid;
    private String authToken;
    private String apiKey;
    private String apiSecret;
    private String messagingServiceSid;
    private String signatureSecret;
    private String signatureMethod;
    private Duration maxSignatureAge = Duration.ofMinutes(5);
    private boolean allowUnsignedCallbacks;
    private String authorization;
    private String messageIdField = "messageId";
    private String callbackSecret;
    private URI callbackUrl;
    private String statusMessageName = SmsReference.DEFAULT_STATUS_MESSAGE;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);

    /**
     * Checks the configuration of the provider named {@code name} and fails with every problem found.
     *
     * @throws SmsException when it is invalid
     */
    public void validate(String name) {
        List<String> problems = new ArrayList<>();
        String id = provider == null ? null : provider.trim().toLowerCase(Locale.ROOT);
        if (id == null || !Set.of(TWILIO, VONAGE, HTTP).contains(id)) {
            problems.add("provider must be twilio, vonage or http, not '" + provider + "'");
        } else {
            switch (id) {
                case TWILIO -> validateTwilio(problems);
                case VONAGE -> validateVonage(problems);
                default -> validateHttp(problems);
            }
        }
        if (from != null) {
            try {
                PhoneNumbers.requireSender(from, "from");
            } catch (SmsException e) {
                problems.add(e.getMessage());
            }
        }
        if (callbackUrl != null) {
            requireHttpsOrLoopback(
                    callbackUrl,
                    "callback-url",
                    "the provider posts phone numbers and the delivery status to it",
                    problems);
            if (callbackUrl.getRawQuery() != null || callbackUrl.getRawFragment() != null) {
                problems.add("callback-url must not have a query or fragment");
            }
        }
        try {
            SmsReference.requireMessageName(statusMessageName);
        } catch (SmsException e) {
            problems.add("status-message-name: " + e.getMessage());
        }
        requirePositive(connectTimeout, "connect-timeout", problems);
        requirePositive(requestTimeout, "request-timeout", problems);
        if (!problems.isEmpty()) {
            throw new SmsException("Invalid SMS provider configuration '" + name + "': " + String.join("; ", problems));
        }
    }

    private void validateTwilio(List<String> problems) {
        if (accountSid == null || !ACCOUNT_SID.matcher(accountSid).matches()) {
            problems.add("account-sid is required for twilio: 'AC' and 32 hex digits");
        }
        boolean apiKeyAuth = apiKey != null || apiSecret != null;
        if (apiKeyAuth && (isBlank(apiKey) || isBlank(apiSecret))) {
            problems.add("api-key and api-secret must be set together for twilio");
        }
        if (!apiKeyAuth && isBlank(authToken)) {
            problems.add("auth-token (or api-key and api-secret) is required for twilio");
        }
        if (callbackUrl != null && isBlank(authToken)) {
            problems.add("auth-token is required for twilio when callback-url is set: it verifies X-Twilio-Signature");
        }
        if (messagingServiceSid != null
                && !MESSAGING_SERVICE_SID.matcher(messagingServiceSid).matches()) {
            problems.add("messaging-service-sid must be 'MG' and 32 hex digits");
        }
        if (from == null && messagingServiceSid == null) {
            problems.add("from or messaging-service-sid is required for twilio");
        }
        if (baseUrl != null) {
            requireHttpsOrLoopback(baseUrl, "base-url", "every call carries the credentials and the message", problems);
        }
    }

    private void validateVonage(List<String> problems) {
        if (isBlank(apiKey) || isBlank(apiSecret)) {
            problems.add("api-key and api-secret are required for vonage");
        }
        if (from == null) {
            problems.add("from is required for vonage");
        }
        if (baseUrl != null) {
            requireHttpsOrLoopback(baseUrl, "base-url", "every call carries the credentials and the message", problems);
        }
        if (callbackUrl != null && callbackUrl.toString().length() > 100) {
            problems.add("callback-url is longer than the 100 characters Vonage accepts");
        }
        if (signatureSecret != null) {
            if (signatureSecret.isBlank()) {
                problems.add("signature-secret must not be blank");
            }
            if (signatureMethod == null
                    || !VONAGE_SIGNATURE_METHODS.contains(signatureMethod.trim().toLowerCase(Locale.ROOT))) {
                problems.add("signature-method is required with signature-secret: one of md5hash, md5, sha1, sha256,"
                        + " sha512 (as set in the Vonage dashboard)");
            }
            requirePositive(maxSignatureAge, "max-signature-age", problems);
        } else if (callbackUrl != null && !allowUnsignedCallbacks) {
            problems.add("signature-secret (and signature-method) is required for vonage when callback-url is set;"
                    + " set allow-unsigned-callbacks=true to accept unsigned delivery receipts deliberately");
        }
    }

    private void validateHttp(List<String> problems) {
        if (url == null) {
            problems.add("url is required for http");
        } else {
            requireHttpsOrLoopback(url, "url", "every call carries the authorization and the message", problems);
        }
        if (from == null) {
            problems.add("from is required for http");
        }
        if (isBlank(messageIdField)) {
            problems.add("message-id-field must not be blank");
        }
        if (callbackUrl != null && isBlank(callbackSecret)) {
            problems.add("callback-secret is required for http when callback-url is set: it verifies X-Sms-Signature");
        }
    }

    /**
     * An absolute https URL, or plain http for a loopback host (a local stub or test), as the Twilio connector of this
     * repository requires for every URL that carries credentials or personal data.
     */
    private static void requireHttpsOrLoopback(URI uri, String property, String why, List<String> problems) {
        String scheme = uri.getScheme();
        if (scheme == null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null) {
            problems.add(property + " must be an absolute https URL");
            return;
        }
        if (scheme.equalsIgnoreCase("http") && !LOOPBACK.contains(uri.getHost().toLowerCase(Locale.ROOT))) {
            problems.add(property + " must use https (plain http only for localhost, 127.0.0.1 or [::1]): " + why);
        }
    }

    private static void requirePositive(Duration duration, String property, List<String> problems) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            problems.add(property + " must be positive");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** The provider id in lower case. */
    public String providerId() {
        return provider == null ? null : provider.trim().toLowerCase(Locale.ROOT);
    }

    /** Every configured secret, so error messages can be cleaned of them. */
    public List<String> secrets() {
        List<String> secrets = new ArrayList<>();
        for (String secret : new String[] {authToken, apiSecret, signatureSecret, authorization, callbackSecret}) {
            if (secret != null && !secret.isBlank()) {
                secrets.add(secret);
            }
        }
        return secrets;
    }

    public String getProvider() {
        return provider;
    }

    /** {@code twilio}, {@code vonage} or {@code http}. */
    public void setProvider(String provider) {
        this.provider = provider;
    }

    public URI getBaseUrl() {
        return baseUrl;
    }

    /** Twilio and Vonage: the API base URL; defaults to the provider's public API (set it for tests or a proxy). */
    public void setBaseUrl(URI baseUrl) {
        this.baseUrl = baseUrl;
    }

    public URI getUrl() {
        return url;
    }

    /** Generic HTTP gateway: the endpoint that accepts the JSON send request. */
    public void setUrl(URI url) {
        this.url = url;
    }

    public String getFrom() {
        return from;
    }

    /** The default sender: an E.164 number or an alphanumeric sender id. */
    public void setFrom(String from) {
        this.from = from;
    }

    public String getAccountSid() {
        return accountSid;
    }

    /** Twilio: the account SID ({@code AC...}). */
    public void setAccountSid(String accountSid) {
        this.accountSid = accountSid;
    }

    public String getAuthToken() {
        return authToken;
    }

    /** Twilio: the auth token; authenticates sends without an API key and verifies status callbacks. */
    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    public String getApiKey() {
        return apiKey;
    }

    /** Twilio: an API key SID ({@code SK...}); Vonage: the API key. */
    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getApiSecret() {
        return apiSecret;
    }

    /** Twilio: the API key secret; Vonage: the API secret. */
    public void setApiSecret(String apiSecret) {
        this.apiSecret = apiSecret;
    }

    public String getMessagingServiceSid() {
        return messagingServiceSid;
    }

    /** Twilio: send through this Messaging Service ({@code MG...}) instead of a {@code from} number. */
    public void setMessagingServiceSid(String messagingServiceSid) {
        this.messagingServiceSid = messagingServiceSid;
    }

    public String getSignatureSecret() {
        return signatureSecret;
    }

    /** Vonage: the signature secret that signs delivery receipts. */
    public void setSignatureSecret(String signatureSecret) {
        this.signatureSecret = signatureSecret;
    }

    public String getSignatureMethod() {
        return signatureMethod;
    }

    /** Vonage: {@code md5hash}, {@code md5}, {@code sha1}, {@code sha256} or {@code sha512}. */
    public void setSignatureMethod(String signatureMethod) {
        this.signatureMethod = signatureMethod;
    }

    public Duration getMaxSignatureAge() {
        return maxSignatureAge;
    }

    /** Vonage: how far a signed receipt's {@code timestamp} may be from now (default 5 minutes). */
    public void setMaxSignatureAge(Duration maxSignatureAge) {
        this.maxSignatureAge = maxSignatureAge;
    }

    public boolean isAllowUnsignedCallbacks() {
        return allowUnsignedCallbacks;
    }

    /** Vonage: accept delivery receipts without a signature (default false). */
    public void setAllowUnsignedCallbacks(boolean allowUnsignedCallbacks) {
        this.allowUnsignedCallbacks = allowUnsignedCallbacks;
    }

    public String getAuthorization() {
        return authorization;
    }

    /** Generic HTTP gateway: the {@code Authorization} header value sent with every request, or none. */
    public void setAuthorization(String authorization) {
        this.authorization = authorization;
    }

    public String getMessageIdField() {
        return messageIdField;
    }

    /** Generic HTTP gateway: the top-level field of the response that holds the message id (default messageId). */
    public void setMessageIdField(String messageIdField) {
        this.messageIdField = messageIdField;
    }

    public String getCallbackSecret() {
        return callbackSecret;
    }

    /** Generic HTTP gateway: the HMAC-SHA256 key of the {@code X-Sms-Signature} callback header. */
    public void setCallbackSecret(String callbackSecret) {
        this.callbackSecret = callbackSecret;
    }

    public URI getCallbackUrl() {
        return callbackUrl;
    }

    /**
     * The public URL at which the provider reaches this configuration's callback endpoint ({@code
     * https://bpm.example.com/operaton-sms/callbacks/<name>}); no callbacks are requested when it is not set.
     */
    public void setCallbackUrl(URI callbackUrl) {
        this.callbackUrl = callbackUrl;
    }

    public String getStatusMessageName() {
        return statusMessageName;
    }

    /** The default BPMN message the delivery status is correlated to (default SmsDeliveryStatus). */
    public void setStatusMessageName(String statusMessageName) {
        this.statusMessageName = statusMessageName;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    /** The bound of one provider call, response body included (default 30 s). */
    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /**
     * A copy of every setting. The registry validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}. Public because {@code
     * SmsProviders} in the provider package copies as well.
     */
    public SmsProviderConfig copy() {
        SmsProviderConfig copy = new SmsProviderConfig();
        copy.provider = provider;
        copy.baseUrl = baseUrl;
        copy.url = url;
        copy.from = from;
        copy.accountSid = accountSid;
        copy.authToken = authToken;
        copy.apiKey = apiKey;
        copy.apiSecret = apiSecret;
        copy.messagingServiceSid = messagingServiceSid;
        copy.signatureSecret = signatureSecret;
        copy.signatureMethod = signatureMethod;
        copy.maxSignatureAge = maxSignatureAge;
        copy.allowUnsignedCallbacks = allowUnsignedCallbacks;
        copy.authorization = authorization;
        copy.messageIdField = messageIdField;
        copy.callbackSecret = callbackSecret;
        copy.callbackUrl = callbackUrl;
        copy.statusMessageName = statusMessageName;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        return copy;
    }
}
