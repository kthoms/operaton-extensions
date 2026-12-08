/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.net.URI;
import java.time.Duration;

/** Provider configurations of the engine tests; they point at the WireMock server of {@link AbstractSmsEngineTest}. */
public final class TestProviders {

    public static final String TWILIO_ACCOUNT_SID = "AC00000000000000000000000000000000";
    public static final String TWILIO_AUTH_TOKEN = "twilio-test-auth-token";
    public static final String VONAGE_API_KEY = "vonage-key";
    public static final String VONAGE_API_SECRET = "vonage-test-secret";
    public static final String VONAGE_SIGNATURE_SECRET = "vonage-test-signature-secret";
    public static final String GATEWAY_AUTHORIZATION = "Bearer gateway-test-token";
    public static final String GATEWAY_CALLBACK_SECRET = "gateway-test-callback-secret";

    private TestProviders() {}

    static String wiremock() {
        String url = System.getProperty("sms.test.wiremock");
        if (url == null) {
            throw new IllegalStateException(
                    "sms.test.wiremock is not set: AbstractSmsEngineTest starts WireMock first");
        }
        return url;
    }

    public static URI callbackUrl(String name) {
        return URI.create("https://bpm.example.test/operaton-sms/callbacks/" + name);
    }

    public static SmsProviderConfig twilio() {
        return twilio(wiremock());
    }

    public static SmsProviderConfig twilio(String baseUrl) {
        SmsProviderConfig config = new SmsProviderConfig();
        config.setProvider("twilio");
        config.setBaseUrl(URI.create(baseUrl));
        config.setAccountSid(TWILIO_ACCOUNT_SID);
        config.setAuthToken(TWILIO_AUTH_TOKEN);
        config.setFrom("+15005550006");
        config.setCallbackUrl(callbackUrl("twilio"));
        config.setRequestTimeout(Duration.ofSeconds(5));
        return config;
    }

    public static SmsProviderConfig vonage() {
        return vonage(wiremock());
    }

    public static SmsProviderConfig vonage(String baseUrl) {
        SmsProviderConfig config = new SmsProviderConfig();
        config.setProvider("vonage");
        config.setBaseUrl(URI.create(baseUrl));
        config.setApiKey(VONAGE_API_KEY);
        config.setApiSecret(VONAGE_API_SECRET);
        config.setFrom("AcmeClinic");
        config.setSignatureSecret(VONAGE_SIGNATURE_SECRET);
        config.setSignatureMethod("sha256");
        config.setCallbackUrl(callbackUrl("vonage"));
        config.setRequestTimeout(Duration.ofSeconds(5));
        return config;
    }

    /** Vonage with {@code allow-unsigned-callbacks}: anyone who reaches the endpoint can post a receipt. */
    public static SmsProviderConfig vonageUnsigned() {
        SmsProviderConfig config = vonage(wiremock());
        config.setSignatureSecret(null);
        config.setSignatureMethod(null);
        config.setAllowUnsignedCallbacks(true);
        config.setCallbackUrl(callbackUrl("vonage-unsigned"));
        return config;
    }

    public static SmsProviderConfig gateway() {
        return gateway(wiremock());
    }

    public static SmsProviderConfig gateway(String baseUrl) {
        SmsProviderConfig config = new SmsProviderConfig();
        config.setProvider("http");
        config.setUrl(URI.create(baseUrl + "/gateway/sms"));
        config.setAuthorization(GATEWAY_AUTHORIZATION);
        config.setFrom("+4930123456");
        config.setCallbackSecret(GATEWAY_CALLBACK_SECRET);
        config.setCallbackUrl(callbackUrl("gateway"));
        config.setRequestTimeout(Duration.ofSeconds(5));
        return config;
    }
}
