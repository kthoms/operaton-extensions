/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Limits, scrubbing, URL rules, retry waits and the transient code variable. */
class TwilioHardeningTest {

    private final List<Duration> sleeps = new ArrayList<>();
    private TwilioAccountRegistry registry;

    @BeforeEach
    void setUp() {
        TwilioStub.reset();
        sleeps.clear();
        TwilioAccountConfig main = TwilioStub.main();
        main.setMaxRetryWait(Duration.ofSeconds(5));
        registry = new TwilioAccountRegistry(Map.of("main", main), "main", sleeps::add);
    }

    private Map<String, Object> run(
            TwilioAction action, boolean strict, Function<String, TypedValue> variables, Object... keysAndValues) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return action.execute(registry, parameters, Set.of(), strict, variables);
    }

    private Map<String, Object> send(Object... keysAndValues) {
        return run(TwilioAction.SEND_MESSAGE, true, n -> null, keysAndValues);
    }

    private static void stubSend(int status, String body) {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse().withStatus(status).withBody(body)));
    }

    private static void stubCheck(String status) {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .willReturn(aResponse().withBody(TwilioStub.verificationJson(status, "sms"))));
    }

    // --- body limit, media urls ---------------------------------------------------------------

    @Test
    void aWhatsappBodyIsLimitedToTheSame1600CharactersAsAnSms() {
        stubSend(201, TwilioStub.messageJson("queued", "whatsapp:" + TwilioStub.TO, "whatsapp:+14155238886"));

        send("to", "whatsapp:" + TwilioStub.TO, "from", "whatsapp:+14155238886", "body", "x".repeat(1600));
        assertThatThrownBy(() -> send(
                        "to", "whatsapp:" + TwilioStub.TO, "from", "whatsapp:+14155238886", "body", "x".repeat(1601)))
                .hasMessageContaining("at most 1600");
    }

    @Test
    void mediaUrlTextSplitsAtWhitespaceOnlySoCommasAndSemicolonsInUrlsSurvive() {
        stubSend(201, TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM));

        send("to", TwilioStub.TO, "mediaUrl", "https://example.com/a.png?sizes=1,2;v=3\nhttps://example.com/b.png");

        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withRequestBody(equalTo("To=%2B15558675310&From=%2B15005550006"
                                + "&MediaUrl=https%3A%2F%2Fexample.com%2Fa.png%3Fsizes%3D1%2C2%3Bv%3D3"
                                + "&MediaUrl=https%3A%2F%2Fexample.com%2Fb.png")));
    }

    // --- Retry-After --------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"-5", "NaN", "Infinity", "-Infinity", "soon", ""})
    void anInvalidRetryAfterNeverReachesTheSleepAndTheRetryDelayApplies(String retryAfter) {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .inScenario("s")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", retryAfter)
                        .withBody(TwilioStub.errorJson(20429, "Too many requests", 429)))
                .willSetStateTo("ok"));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .inScenario("s")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        assertThat(send("to", TwilioStub.TO, "body", "x")).containsEntry("status", "queued");

        assertThat(sleeps).containsExactly(Duration.ofMillis(5));
    }

    @Test
    void anHttpDateRetryAfterInThePastWaitsZero() {
        String past =
                DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now().minusMinutes(5));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .inScenario("d")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", past)
                        .withBody(TwilioStub.errorJson(20429, "Too many requests", 429)))
                .willSetStateTo("ok"));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .inScenario("d")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        send("to", TwilioStub.TO, "body", "x");

        assertThat(sleeps).containsExactly(Duration.ZERO);
    }

    // --- scrubbing ----------------------------------------------------------------------------

    @Test
    void emailAddressesAndSeparatedNumbersInTwilioTextAreMasked() {
        stubSend(
                400,
                TwilioStub.errorJson(
                        21211,
                        "Invalid for alice@example.com and +1 (555) 867-5310 and " + "SID " + TwilioStub.MESSAGE_SID,
                        400));

        assertThatThrownBy(() -> send("to", TwilioStub.TO, "body", "x"))
                .isInstanceOf(TwilioApiException.class)
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("alice", "867", "555")
                        .contains("***@***")
                        .contains(TwilioStub.MESSAGE_SID));
    }

    @Test
    void aCallbackUrlWithCredentialsIsNeverEchoedInAnErrorMessage() {
        String callback = "https://twilio:s3cr3t-pass@hooks.example.com/status";
        stubSend(
                400,
                TwilioStub.errorJson(
                        21609, "StatusCallback URL " + callback + " is not valid; user twilio:s3cr3t-pass", 400));

        assertThatThrownBy(() ->
                        send("to", TwilioStub.TO, "body", "x", "statusCallback", callback, "bpmnErrorOn", "21609"))
                .isInstanceOfSatisfying(
                        org.operaton.bpm.engine.delegate.BpmnError.class,
                        e -> assertThat(e.getMessage())
                                .doesNotContain("s3cr3t", "hooks.example.com")
                                .contains("Twilio error 21609"));
    }

    // --- callback urls ------------------------------------------------------------------------

    @Test
    void aStatusCallbackMustBeHttpsExceptForLoopback() {
        assertThatThrownBy(() -> send(
                        "to", TwilioStub.TO, "body", "x", "statusCallback", "http://user:hunter2x@hooks.example.com/s"))
                .hasMessageContaining("must use https")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("hunter2x", "hooks.example.com"));
        assertThatThrownBy(() -> send("to", TwilioStub.TO, "body", "x", "statusCallback", "https://exa mple.com/ s"))
                .hasMessageContaining("not a valid URL")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("exa mple"));
        assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();

        stubSend(201, TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM));
        send("to", TwilioStub.TO, "body", "x", "statusCallback", "http://localhost:9/status");
        send("to", TwilioStub.TO, "body", "x", "statusCallback", "https://hooks.example.com/status");
    }

    // --- code and codeVariable ----------------------------------------------------------------

    @Test
    void aNumericCodeIsRefusedBecauseItWouldLoseLeadingZeros() {
        assertThatThrownBy(() -> run(TwilioAction.VERIFY_CHECK, true, n -> null, "to", TwilioStub.TO, "code", 12345))
                .hasMessageContaining("must be text")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("12345"));
    }

    @Test
    void theCodeIsReadFromATransientVariable() {
        stubCheck("approved");

        Map<String, Object> result = run(
                TwilioAction.VERIFY_CHECK,
                true,
                name -> "otp".equals(name) ? Variables.stringValue("012345", true) : null,
                "to",
                TwilioStub.TO,
                "codeVariable",
                "otp");

        assertThat(result).containsEntry("approved", true);
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.CHECK_PATH))
                        .withRequestBody(equalTo("To=%2B15558675310&Code=012345")));
    }

    @Test
    void aPersistedCodeVariableFailsLoudlyWithoutEchoingTheCode() {
        assertThatThrownBy(() -> run(
                        TwilioAction.VERIFY_CHECK,
                        true,
                        name -> Variables.stringValue("987654", false),
                        "to",
                        TwilioStub.TO,
                        "codeVariable",
                        "otp"))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("not transient")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("987654"));
        assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void codeVariableProblemsFailBeforeAnyRequest() {
        assertThatThrownBy(() ->
                        run(TwilioAction.VERIFY_CHECK, true, n -> null, "to", TwilioStub.TO, "codeVariable", "otp"))
                .hasMessageContaining("does not exist");
        assertThatThrownBy(() -> run(
                        TwilioAction.VERIFY_CHECK,
                        true,
                        n -> Variables.stringValue("123456", true),
                        "to",
                        TwilioStub.TO,
                        "codeVariable",
                        "otp",
                        "code",
                        "123456"))
                .hasMessageContaining("either 'code' or 'codeVariable'");
        assertThatThrownBy(() -> run(
                        TwilioAction.VERIFY_CHECK,
                        true,
                        n -> Variables.integerValue(123456, true),
                        "to",
                        TwilioStub.TO,
                        "codeVariable",
                        "otp"))
                .hasMessageContaining("as text");
        assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
    }

    // --- strictness ---------------------------------------------------------------------------

    @Test
    void aDelegateIgnoresUnknownNamesButAConnectorRejectsThem() {
        stubSend(201, TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM));

        run(
                TwilioAction.SEND_MESSAGE,
                false,
                n -> null,
                "to",
                TwilioStub.TO,
                "body",
                "x",
                "loopCounter",
                0,
                "recipient",
                "r");
        assertThatThrownBy(() -> send("to", TwilioStub.TO, "body", "x", "loopCounter", 0))
                .hasMessageContaining("unknown parameter 'loopCounter'");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "authToken",
                "auth-token",
                "ACCOUNT_SID",
                "apiKey",
                "api-key-secret",
                "password",
                "Authorization",
                "baseUrl",
                "headers"
            })
    void namesThatLookLikeCredentialsAreRefusedEvenByDelegates(String name) {
        for (boolean strict : new boolean[] {true, false}) {
            assertThatThrownBy(() -> run(
                            TwilioAction.SEND_MESSAGE,
                            strict,
                            n -> null,
                            "to",
                            TwilioStub.TO,
                            "body",
                            "x",
                            name,
                            "leak"))
                    .isInstanceOf(TwilioException.class)
                    .hasMessageContaining("credentials and endpoints are configuration")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("leak"));
        }
        assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
    }

    // --- registry snapshot --------------------------------------------------------------------

    @Test
    void theRegistryWorksOnAFrozenSnapshotOfTheConfiguration() {
        TwilioAccountConfig original = TwilioStub.main();
        TwilioAccountRegistry snapshot = new TwilioAccountRegistry(Map.of("a", original), null);

        original.setMaxRetries(9);
        original.setAuthToken("changed");

        TwilioAccountConfig held = snapshot.account("a").config();
        assertThat(held.getMaxRetries()).isEqualTo(2);
        assertThat(held.getAuthToken()).isEqualTo(TwilioStub.AUTH_TOKEN);
        assertThatThrownBy(() -> held.setMaxRetries(1000))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("cannot be changed");
    }

    @Test
    void theDeclaredResultNamesAreExactlyTheResultsOfEveryOperation() {
        stubSend(201, TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM));
        TwilioStub.SERVER.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
                        urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse().withBody(TwilioStub.messageJson("sent", TwilioStub.TO, TwilioStub.FROM))));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                .willReturn(aResponse().withStatus(201).withBody(TwilioStub.verificationJson("pending", "sms"))));
        stubCheck("approved");

        assertThat(send("to", TwilioStub.TO, "body", "x").keySet())
                .containsExactlyInAnyOrderElementsOf(TwilioAction.SEND_MESSAGE.resultNames());
        assertThat(run(TwilioAction.FETCH_MESSAGE, true, n -> null, "messageSid", TwilioStub.MESSAGE_SID)
                        .keySet())
                .containsExactlyInAnyOrderElementsOf(TwilioAction.FETCH_MESSAGE.resultNames());
        assertThat(run(TwilioAction.VERIFY_START, true, n -> null, "to", TwilioStub.TO)
                        .keySet())
                .containsExactlyInAnyOrderElementsOf(TwilioAction.VERIFY_START.resultNames());
        assertThat(run(TwilioAction.VERIFY_CHECK, true, n -> null, "to", TwilioStub.TO, "code", "123456")
                        .keySet())
                .containsExactlyInAnyOrderElementsOf(TwilioAction.VERIFY_CHECK.resultNames());
    }
}
