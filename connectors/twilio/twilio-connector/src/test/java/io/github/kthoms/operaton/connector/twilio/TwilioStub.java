/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;

/**
 * One WireMock server for the whole test JVM, standing in for api.twilio.com and verify.twilio.com. The
 * engine configuration ({@code operaton.cfg.xml}) learns its port from the system property {@code
 * twilio.test.port}. Every test starts with {@link #reset()}. All identifiers and secrets are fake.
 */
public final class TwilioStub {

    public static final String ACCOUNT_SID = "AC" + "a".repeat(32);
    public static final String AUTH_TOKEN = "test-auth-token-not-real";
    public static final String API_KEY_SID = "SK" + "b".repeat(32);
    public static final String API_KEY_SECRET = "test-api-key-secret-not-real";
    public static final String MESSAGING_SERVICE_SID = "MG" + "c".repeat(32);
    public static final String VERIFY_SERVICE_SID = "VA" + "d".repeat(32);
    public static final String CONTENT_SID = "HX" + "e".repeat(32);
    public static final String MESSAGE_SID = "SM" + "1".repeat(32);
    public static final String VERIFICATION_SID = "VE" + "2".repeat(32);
    public static final String FROM = "+15005550006";
    public static final String TO = "+15558675310";

    public static final String MESSAGES_PATH = "/2010-04-01/Accounts/" + ACCOUNT_SID + "/Messages.json";
    public static final String MESSAGE_PATH =
            "/2010-04-01/Accounts/" + ACCOUNT_SID + "/Messages/" + MESSAGE_SID + ".json";
    public static final String VERIFICATIONS_PATH = "/v2/Services/" + VERIFY_SERVICE_SID + "/Verifications";
    public static final String CHECK_PATH = "/v2/Services/" + VERIFY_SERVICE_SID + "/VerificationCheck";

    public static final WireMockServer SERVER =
            new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SERVER.start();
        System.setProperty("twilio.test.port", String.valueOf(SERVER.port()));
        Runtime.getRuntime().addShutdownHook(new Thread(SERVER::stop));
    }

    private TwilioStub() {}

    public static String url() {
        return "http://localhost:" + SERVER.port();
    }

    public static void reset() {
        SERVER.resetAll();
    }

    /** An auth-token account with a default sender and Verify service for the stub server. */
    public static TwilioAccountConfig main() {
        TwilioAccountConfig config = base();
        config.setAuthToken(AUTH_TOKEN);
        config.setDefaultFrom(FROM);
        config.setDefaultVerifyServiceSid(VERIFY_SERVICE_SID);
        return config;
    }

    /** An API-key account with a default Messaging Service for the stub server. */
    public static TwilioAccountConfig key() {
        TwilioAccountConfig config = base();
        config.setApiKeySid(API_KEY_SID);
        config.setApiKeySecret(API_KEY_SECRET);
        config.setDefaultMessagingServiceSid(MESSAGING_SERVICE_SID);
        return config;
    }

    private static TwilioAccountConfig base() {
        TwilioAccountConfig config = new TwilioAccountConfig();
        config.setAccountSid(ACCOUNT_SID);
        config.setBaseUrl(url() + "/2010-04-01");
        config.setVerifyBaseUrl(url() + "/v2");
        config.setRetryDelay(Duration.ofMillis(5));
        return config;
    }

    /** Factory methods for {@code operaton.cfg.xml}. */
    public static TwilioAccountConfig mainForEngine() {
        return main();
    }

    public static TwilioAccountConfig keyForEngine() {
        return key();
    }

    /** The message resource of the Twilio API reference (Message, create). */
    public static String messageJson(String status, String to, String from) {
        return "{\"account_sid\":\"" + ACCOUNT_SID + "\",\"api_version\":\"2010-04-01\",\"body\":\"Hi\","
                + "\"date_created\":\"Thu, 30 Jul 2015 20:12:31 +0000\",\"date_sent\":null,"
                + "\"date_updated\":\"Thu, 30 Jul 2015 20:12:33 +0000\",\"direction\":\"outbound-api\","
                + "\"error_code\":null,\"error_message\":null,\"from\":" + quote(from)
                + ",\"messaging_service_sid\":null,\"num_media\":\"0\",\"num_segments\":\"1\",\"price\":null,"
                + "\"price_unit\":null,\"sid\":\"" + MESSAGE_SID + "\",\"status\":\"" + status + "\",\"to\":"
                + quote(to) + ",\"uri\":\"/2010-04-01/Accounts/" + ACCOUNT_SID + "/Messages/" + MESSAGE_SID
                + ".json\"}";
    }

    /** The verification resource of the Twilio Verify API reference. */
    public static String verificationJson(String status, String channel) {
        return "{\"sid\":\"" + VERIFICATION_SID + "\",\"service_sid\":\"" + VERIFY_SERVICE_SID + "\",\"account_sid\":\""
                + ACCOUNT_SID + "\",\"to\":\"" + TO + "\",\"channel\":\"" + channel + "\",\"status\":\"" + status
                + "\",\"valid\":" + "approved".equals(status) + ",\"date_created\":\"2015-07-30T20:00:00Z\"}";
    }

    /** Twilio's error body, see https://www.twilio.com/docs/usage/twilios-response#response-formats-exceptions */
    public static String errorJson(int code, String message, int status) {
        return "{\"code\":" + code + ",\"message\":\"" + message
                + "\",\"more_info\":\"https://www.twilio.com/docs/errors/" + code + "\",\"status\":" + status + "}";
    }

    private static String quote(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }
}
