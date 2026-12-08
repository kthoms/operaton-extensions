/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.sms.DeliveryOutcome;
import io.github.kthoms.operaton.connector.sms.DeliveryReport;
import io.github.kthoms.operaton.connector.sms.SmsMessage;
import io.github.kthoms.operaton.connector.sms.SmsProviderConfig;
import io.github.kthoms.operaton.connector.sms.SmsReference;
import io.github.kthoms.operaton.connector.sms.SmsSendException;
import io.github.kthoms.operaton.connector.sms.SmsSendResult;
import io.github.kthoms.operaton.connector.sms.TestProviders;
import io.github.kthoms.operaton.connector.sms.callback.CallbackRejectedException;
import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.internal.Forms;
import io.github.kthoms.operaton.connector.sms.internal.Signatures;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Provider requests, error mapping, signatures and status mapping against WireMock. */
class ProviderTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String TO = "+4915112345678";
    private static WireMockServer wiremock;
    private static String base;

    private final SmsReference reference = SmsReference.create("pi-1", "SmsDeliveryStatus");

    @BeforeAll
    static void startWireMock() {
        wiremock = new WireMockServer(wireMockConfig().dynamicPort());
        wiremock.start();
        base = "http://localhost:" + wiremock.port();
    }

    @AfterAll
    static void stopWireMock() {
        wiremock.stop();
    }

    @BeforeEach
    void reset() {
        wiremock.resetAll();
    }

    private static SmsProvider provider(String name, SmsProviderConfig config) {
        return SmsProviders.create(name, config, CLOCK);
    }

    private static SmsMessage message(String from, String text) {
        return new SmsMessage(null, TO, from, text, "SmsDeliveryStatus");
    }

    @Test
    void twilioSignatureMatchesTheDocumentedExample() {
        // https://www.twilio.com/docs/usage/security (worked example)
        Map<String, List<String>> parameters = new LinkedHashMap<>();
        parameters.put("CallSid", List.of("CA1234567890ABCDE"));
        parameters.put("Caller", List.of("+14158675310"));
        parameters.put("Digits", List.of("1234"));
        parameters.put("From", List.of("+14158675310"));
        parameters.put("To", List.of("+18005551212"));

        assertThat(TwilioProvider.signature("12345", "https://example.com/myapp.php?foo=1&bar=2", parameters))
                .isEqualTo("L/OH5YylLD5NRKLltdqwSvS0BnU=");
    }

    @Test
    void twilioCallbackSignedWithOrWithoutTheDefaultPortIsAccepted() {
        SmsProvider twilio = provider("t", TestProviders.twilio(base));
        String query = "ref=" + Forms.encode("1:SmsDeliveryStatus:0123456789abcdef");
        String body = "MessageSid=SM1&MessageStatus=delivered";
        for (String signedUrl : List.of(
                TestProviders.callbackUrl("twilio").toString(),
                "https://bpm.example.test:443/operaton-sms/callbacks/twilio")) {
            String signature = TestSignatures.twilio(TestProviders.TWILIO_AUTH_TOKEN, signedUrl + "?" + query, body);
            assertThat(twilio.parseCallback(twilioRequest(query, body, signature))
                            .messageId())
                    .as(signedUrl)
                    .isEqualTo("SM1");
        }
        String otherPort = TestSignatures.twilio(
                TestProviders.TWILIO_AUTH_TOKEN,
                "https://bpm.example.test:8443/operaton-sms/callbacks/twilio?" + query,
                body);
        assertThatThrownBy(() -> twilio.parseCallback(twilioRequest(query, body, otherPort)))
                .hasMessageContaining(
                        "does not match the callback-url https://bpm.example.test/operaton-sms/callbacks/twilio");
    }

    private static CallbackRequest twilioRequest(String query, String body, String signature) {
        return new CallbackRequest(
                "t",
                "POST",
                Map.of(
                        "Content-Type", List.of("application/x-www-form-urlencoded"),
                        "X-Twilio-Signature", List.of(signature)),
                query,
                body);
    }

    @Test
    void twilioUsesTheApiKeyAndMessagingServiceWhenConfigured() {
        SmsProviderConfig config = TestProviders.twilio(base);
        config.setApiKey("SKkey");
        config.setApiSecret("api-secret-value");
        config.setFrom(null);
        config.setMessagingServiceSid("MG0123456789abcdef0123456789abcdef");
        wiremock.stubFor(post(urlEqualTo("/2010-04-01/Accounts/" + TestProviders.TWILIO_ACCOUNT_SID + "/Messages.json"))
                .willReturn(aResponse().withStatus(201).withBody("{\"sid\":\"SM9\",\"status\":\"accepted\"}")));

        SmsSendResult result = provider("t", config).send(message(null, "Hi"), reference);

        assertThat(result.messageId()).isEqualTo("SM9");
        assertThat(result.providerStatus()).isEqualTo("accepted");
        var request = wiremock.findAll(anyRequestedFor(anyUrl())).get(0);
        assertThat(request.getHeader("Authorization")).isEqualTo("Basic U0trZXk6YXBpLXNlY3JldC12YWx1ZQ==");
        assertThat(Forms.first(Forms.decode(request.getBodyAsString())))
                .containsEntry("MessagingServiceSid", "MG0123456789abcdef0123456789abcdef")
                .doesNotContainKey("From");
    }

    @Test
    void twilioErrorsAreCleanedOfSecretsAndNumbers() {
        SmsProviderConfig config = TestProviders.twilio(base);
        wiremock.stubFor(post(anyUrl())
                .willReturn(aResponse()
                        .withStatus(401)
                        .withBody("{\"code\":20003,\"message\":\"Authenticate with " + TestProviders.TWILIO_AUTH_TOKEN
                                + " for " + TO + "\"}")));

        assertThatThrownBy(() -> provider("t", config).send(message("+15005550006", "Hi"), reference))
                .isInstanceOf(SmsSendException.class)
                .hasMessageContaining("HTTP 401, Twilio error 20003")
                .hasMessageNotContaining(TestProviders.TWILIO_AUTH_TOKEN)
                .hasMessageNotContaining(TO)
                .satisfies(e -> {
                    SmsSendException failure = (SmsSendException) e;
                    assertThat(failure.getHttpStatus()).isEqualTo(401);
                    assertThat(failure.getProviderCode()).isEqualTo("20003");
                });
    }

    @Test
    void twilioAnswerWithoutSidFails() {
        wiremock.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(201).withBody("{\"status\":\"queued\"}")));

        assertThatThrownBy(
                        () -> provider("t", TestProviders.twilio(base)).send(message("+15005550006", "Hi"), reference))
                .isInstanceOf(SmsSendException.class)
                .hasMessageContaining("without a message sid");
    }

    @Test
    void slowProviderTimesOut() {
        SmsProviderConfig config = TestProviders.twilio(base);
        config.setRequestTimeout(Duration.ofMillis(300));
        wiremock.stubFor(post(anyUrl())
                .willReturn(aResponse().withStatus(201).withFixedDelay(2000).withBody("{\"sid\":\"SM1\"}")));

        assertThatThrownBy(() -> provider("t", config).send(message("+15005550006", "Hi"), reference))
                .isInstanceOf(SmsSendException.class)
                .hasMessageContaining("HttpTimeoutException")
                .hasMessageContaining("may or may not have been accepted");
    }

    @Test
    void twilioStatusesMapToOutcomes() {
        assertThat(TwilioProvider.outcome("delivered")).isEqualTo(DeliveryOutcome.DELIVERED);
        assertThat(TwilioProvider.outcome("read")).isEqualTo(DeliveryOutcome.DELIVERED);
        assertThat(TwilioProvider.outcome("undelivered")).isEqualTo(DeliveryOutcome.FAILED);
        assertThat(TwilioProvider.outcome("failed")).isEqualTo(DeliveryOutcome.FAILED);
        assertThat(TwilioProvider.outcome("canceled")).isEqualTo(DeliveryOutcome.FAILED);
        assertThat(TwilioProvider.outcome("sent")).isEqualTo(DeliveryOutcome.PENDING);
        assertThatThrownBy(() -> TwilioProvider.outcome("teleported"))
                .isInstanceOf(CallbackRejectedException.class)
                .hasMessageContaining("teleported");
    }

    @Test
    void vonageSendsUnicodeForNonGsmTextAndReportsRejectedParts() {
        wiremock.stubFor(post(urlEqualTo("/sms/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"message-count\":\"2\",\"messages\":[{\"message-id\":\"A\",\"status\":\"0\"},"
                                + "{\"status\":\"9\",\"error-text\":\"Quota exceeded for " + TO + "\"}]}")));

        assertThatThrownBy(() ->
                        provider("v", TestProviders.vonage(base)).send(message("AcmeClinic", "Termin 🦷"), reference))
                .isInstanceOf(SmsSendException.class)
                .hasMessageContaining("part 2 of 2 with Vonage status 9")
                .hasMessageContaining("earlier parts were accepted")
                .hasMessageNotContaining(TO);
        Map<String, String> form = Forms.first(
                Forms.decode(wiremock.findAll(anyRequestedFor(anyUrl())).get(0).getBodyAsString()));
        assertThat(form).containsEntry("type", "unicode").containsEntry("client-ref", reference.toString());
        assertThat(VonageProvider.isGsm7("Grüße [9:00] €5")).isTrue();
        assertThat(VonageProvider.isGsm7("Termin 🦷")).isFalse();
    }

    @Test
    void vonageReferenceLongerThanHundredCharactersIsRefusedBeforeSending() {
        SmsReference longReference = SmsReference.create("p".repeat(64), "A".repeat(30));

        assertThatThrownBy(() ->
                        provider("v", TestProviders.vonage(base)).send(message("AcmeClinic", "Hi"), longReference))
                .hasMessageContaining("more than the 100 Vonage accepts");
        assertThat(wiremock.findAll(anyRequestedFor(anyUrl()))).isEmpty();
    }

    @Test
    void vonageReceiptsAreVerifiedInEveryMethodAndFormat() {
        SmsProvider vonage = provider("v", TestProviders.vonage(base));
        Map<String, String> receipt = new TreeMap<>(Map.of(
                "messageId", "V1",
                "status", "delivered",
                "err-code", "0",
                "client-ref", reference.toString(),
                "timestamp", Long.toString(NOW.getEpochSecond() - 60)));
        receipt.put("sig", TestSignatures.vonage("sha256", TestProviders.VONAGE_SIGNATURE_SECRET, withoutSig(receipt)));
        String query = Forms.encode(receipt);

        DeliveryReport viaGet = vonage.parseCallback(new CallbackRequest("v", "GET", Map.of(), query, ""));
        DeliveryReport viaForm = vonage.parseCallback(new CallbackRequest(
                "v", "POST", Map.of("Content-Type", List.of("application/x-www-form-urlencoded")), null, query));

        assertThat(viaGet).isEqualTo(viaForm);
        assertThat(viaGet.outcome()).isEqualTo(DeliveryOutcome.DELIVERED);
        assertThat(viaGet.errorCode()).isNull();
        assertThat(viaGet.reference()).isEqualTo(reference.toString());

        Map<String, String> stale = new TreeMap<>(withoutSig(receipt));
        stale.put("timestamp", Long.toString(NOW.getEpochSecond() - 600));
        stale.put("sig", TestSignatures.vonage("sha256", TestProviders.VONAGE_SIGNATURE_SECRET, stale));
        assertThatThrownBy(
                        () -> vonage.parseCallback(new CallbackRequest("v", "GET", Map.of(), Forms.encode(stale), "")))
                .isInstanceOfSatisfying(
                        CallbackRejectedException.class,
                        e -> assertThat(e.getCode()).isEqualTo("stale_signature"));

        Map<String, String> unsigned = withoutSig(receipt);
        assertThatThrownBy(() ->
                        vonage.parseCallback(new CallbackRequest("v", "GET", Map.of(), Forms.encode(unsigned), "")))
                .isInstanceOfSatisfying(
                        CallbackRejectedException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
    }

    @Test
    void vonageSignatureMethodsFollowTheSigningGuide() {
        Map<String, String> parameters = Map.of("b", "x=y&z", "a", "1");
        // "&a=1&b=x_y_z", per https://developer.vonage.com/en/getting-started/concepts/signing-messages
        String data = "&a=1&b=x_y_z";
        assertThat(TestSignatures.vonage("md5hash", "s", parameters))
                .isEqualTo(HexFormat.of().formatHex(Signatures.digest("MD5", data + "s")));
        assertThat(TestSignatures.vonage("sha512", "s", parameters))
                .isEqualTo(HexFormat.of().formatHex(Signatures.hmac("HmacSHA512", "s", data)));
        assertThat(VonageProvider.outcome("expired")).isEqualTo(DeliveryOutcome.FAILED);
        assertThat(VonageProvider.outcome("unknown")).isEqualTo(DeliveryOutcome.UNKNOWN);
        assertThat(VonageProvider.outcome("buffered")).isEqualTo(DeliveryOutcome.PENDING);
    }

    @Test
    void unsignedVonageReceiptsAreAcceptedOnlyWhenAllowed() {
        SmsProviderConfig config = TestProviders.vonage(base);
        config.setSignatureSecret(null);
        config.setSignatureMethod(null);
        config.setAllowUnsignedCallbacks(true);

        DeliveryReport report = provider("v", config)
                .parseCallback(new CallbackRequest(
                        "v",
                        "POST",
                        Map.of("Content-Type", List.of("application/json")),
                        null,
                        "{\"messageId\":\"V2\",\"status\":\"rejected\",\"err-code\":\"7\",\"client-ref\":\"r\"}"));

        assertThat(report.outcome()).isEqualTo(DeliveryOutcome.FAILED);
        assertThat(report.errorCode()).isEqualTo("7");
    }

    @Test
    void gatewayFailuresAndMissingMessageIdFail() {
        wiremock.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse().withStatus(200).withBody("{\"id\":\"x\"}")));
        SmsProvider gateway = provider("g", TestProviders.gateway(base));

        assertThatThrownBy(() -> gateway.send(message("+4930123456", "Hi"), reference))
                .hasMessageContaining("without the message id field 'messageId'");

        wiremock.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse().withStatus(500).withBody("token " + TestProviders.GATEWAY_AUTHORIZATION)));
        assertThatThrownBy(() -> gateway.send(message("+4930123456", "Hi"), reference))
                .hasMessageContaining("HTTP 500")
                .hasMessageNotContaining(TestProviders.GATEWAY_AUTHORIZATION);
    }

    @Test
    void gatewayCallbackSignatureIsChecked() {
        SmsProvider gateway = provider("g", TestProviders.gateway(base));
        String body = "{\"reference\":\"r\",\"messageId\":\"m\",\"status\":\"expired\",\"errorCode\":\"E1\"}";

        DeliveryReport report = gateway.parseCallback(new CallbackRequest(
                "g",
                "POST",
                Map.of("X-Sms-Signature", List.of(TestSignatures.gateway(TestProviders.GATEWAY_CALLBACK_SECRET, body))),
                null,
                body));
        assertThat(report.outcome()).isEqualTo(DeliveryOutcome.FAILED);
        assertThat(report.errorCode()).isEqualTo("E1");

        assertThatThrownBy(() -> gateway.parseCallback(new CallbackRequest(
                        "g",
                        "POST",
                        Map.of("X-Sms-Signature", List.of(TestSignatures.gateway("other", body))),
                        null,
                        body)))
                .isInstanceOfSatisfying(
                        CallbackRejectedException.class,
                        e -> assertThat(e.getCode()).isEqualTo("invalid_signature"));
    }

    private static Map<String, String> withoutSig(Map<String, String> fields) {
        Map<String, String> copy = new TreeMap<>(fields);
        copy.remove("sig");
        return copy;
    }
}
