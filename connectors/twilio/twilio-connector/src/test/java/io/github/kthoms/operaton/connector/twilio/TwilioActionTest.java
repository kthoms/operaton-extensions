/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.http.Fault;
import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation against a stubbed Twilio, without an engine. The request and response shapes are those of
 * the Twilio API references: Message create/fetch (https://www.twilio.com/docs/messaging/api/message-resource),
 * Content templates (https://www.twilio.com/docs/content), Verify (https://www.twilio.com/docs/verify/api).
 */
class TwilioActionTest {

    private final List<Duration> sleeps = new ArrayList<>();
    private TwilioAccountRegistry registry;

    @BeforeEach
    void setUp() {
        TwilioStub.reset();
        sleeps.clear();
        TwilioAccountConfig main = TwilioStub.main();
        main.setMaxRetryWait(Duration.ofSeconds(5));
        registry = new TwilioAccountRegistry(Map.of("main", main, "key", TwilioStub.key()), "main", sleeps::add);
    }

    private Map<String, Object> run(TwilioAction action, Object... keysAndValues) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return action.execute(registry, parameters, Set.of(), true, name -> null);
    }

    private static void stubSend(int status, String body) {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    private static int requests(String path) {
        return TwilioStub.SERVER
                .countRequestsMatching(postRequestedFor(urlPathEqualTo(path)).build())
                .getCount();
    }

    // --- send -------------------------------------------------------------------------------

    /** ERR-9: Twilio accepted the message, a non-numeric counter must not fail the job (a retry would send again). */
    @ParameterizedTest
    @CsvSource({"num_segments, numSegments", "error_code, errorCode"})
    void aConfirmedSendWithANonNumericCounterCompletesAndLeavesThatResultUnsetWithAWarning(
            String field, String result) {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(TwilioAction.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String json = TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM);
            json = json.contains("\"" + field + "\":null")
                    ? json.replace("\"" + field + "\":null", "\"" + field + "\":\"abc\"")
                    : json.replace("\"" + field + "\":\"1\"", "\"" + field + "\":\"abc\"");
            stubSend(201, json);

            Map<String, Object> out = run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "Hi");

            assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(1);
            assertThat(out).doesNotContainKey(result).containsEntry("messageSid", TwilioStub.MESSAGE_SID);
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .singleElement()
                    .satisfies(e -> assertThat(e.getFormattedMessage())
                            .contains(TwilioStub.MESSAGE_SID)
                            .contains("'" + field + "'")
                            .contains(result)
                            .doesNotContain("abc"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aFetchWithANonNumericCounterStillFailsLoudlyBecauseItChangesNothing() {
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse()
                        .withBody(TwilioStub.messageJson("delivered", TwilioStub.TO, TwilioStub.FROM)
                                .replace("\"num_segments\":\"1\"", "\"num_segments\":\"abc\""))));

        assertThatThrownBy(() -> run(TwilioAction.FETCH_MESSAGE, "messageSid", TwilioStub.MESSAGE_SID))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("non-numeric 'num_segments'");
    }

    @Test
    void sendsASmsWithTheAccountsDefaultSenderAndBasicAuthentication() {
        stubSend(201, TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM));

        Map<String, Object> result = run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "Your code & more: ä");

        assertThat(result)
                .containsEntry("messageSid", TwilioStub.MESSAGE_SID)
                .containsEntry("status", "queued")
                .containsEntry("to", TwilioStub.TO)
                .containsEntry("from", TwilioStub.FROM)
                .containsEntry("numSegments", 1L)
                .containsEntry("numMedia", 0L)
                .containsEntry("direction", "outbound-api")
                .containsEntry("errorCode", null);
        String basic = Base64.getEncoder()
                .encodeToString(
                        (TwilioStub.ACCOUNT_SID + ":" + TwilioStub.AUTH_TOKEN).getBytes(StandardCharsets.UTF_8));
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withHeader("Authorization", equalTo("Basic " + basic))
                        .withHeader("Content-Type", containing("application/x-www-form-urlencoded"))
                        .withRequestBody(
                                equalTo("To=%2B15558675310&From=%2B15005550006&Body=Your+code+%26+more%3A+%C3%A4")));
    }

    @Test
    void anApiKeyAccountAuthenticatesWithTheKeyAndSendsThroughItsMessagingService() {
        stubSend(201, TwilioStub.messageJson("queued", TwilioStub.TO, null));

        run(
                TwilioAction.SEND_MESSAGE,
                "account",
                "key",
                "to",
                TwilioStub.TO,
                "body",
                "Hi",
                "statusCallback",
                "https://example.com/twilio/status");

        String basic = Base64.getEncoder()
                .encodeToString(
                        (TwilioStub.API_KEY_SID + ":" + TwilioStub.API_KEY_SECRET).getBytes(StandardCharsets.UTF_8));
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withHeader("Authorization", equalTo("Basic " + basic))
                        .withRequestBody(
                                equalTo("To=%2B15558675310&MessagingServiceSid=" + TwilioStub.MESSAGING_SERVICE_SID
                                        + "&Body=Hi&StatusCallback=https%3A%2F%2Fexample.com%2Ftwilio%2Fstatus")));
    }

    @Test
    void sendsAnMmsWithSeveralMediaUrls() {
        stubSend(201, TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM));

        run(
                TwilioAction.SEND_MESSAGE,
                "to",
                TwilioStub.TO,
                "mediaUrl",
                List.of("https://example.com/a.png", "https://example.com/b.png"));

        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withRequestBody(
                                equalTo(
                                        "To=%2B15558675310&From=%2B15005550006"
                                                + "&MediaUrl=https%3A%2F%2Fexample.com%2Fa.png&MediaUrl=https%3A%2F%2Fexample.com%2Fb.png")));
    }

    @Test
    void sendsAWhatsappTemplateWithVariablesGivenAsAMap() {
        stubSend(201, TwilioStub.messageJson("queued", "whatsapp:" + TwilioStub.TO, "whatsapp:+14155238886"));

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("1", "Alice");
        variables.put("2", "12 \"pm\"");
        run(
                TwilioAction.SEND_MESSAGE,
                "to",
                "whatsapp:" + TwilioStub.TO,
                "from",
                "whatsapp:+14155238886",
                "contentSid",
                TwilioStub.CONTENT_SID,
                "contentVariables",
                variables);

        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withRequestBody(
                                equalTo(
                                        "To=whatsapp%3A%2B15558675310&From=whatsapp%3A%2B14155238886"
                                                + "&ContentSid=" + TwilioStub.CONTENT_SID
                                                + "&ContentVariables=%7B%221%22%3A%22Alice%22%2C%222%22%3A%2212+%5C%22pm%5C%22%22%7D")));
    }

    @Test
    void contentVariablesMayBeTheTextOfAJsonObject() {
        stubSend(201, TwilioStub.messageJson("queued", "whatsapp:" + TwilioStub.TO, "whatsapp:+14155238886"));

        run(
                TwilioAction.SEND_MESSAGE,
                "to",
                "whatsapp:" + TwilioStub.TO,
                "from",
                "whatsapp:+14155238886",
                "contentSid",
                TwilioStub.CONTENT_SID,
                "contentVariables",
                "{\"1\":\"Bob\"}");

        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withRequestBody(
                                equalTo("To=whatsapp%3A%2B15558675310&From=whatsapp%3A%2B14155238886" + "&ContentSid="
                                        + TwilioStub.CONTENT_SID + "&ContentVariables=%7B%221%22%3A%22Bob%22%7D")));
    }

    @Test
    void invalidSendParametersFailBeforeAnyRequestAndNeverEchoTheNumber() {
        String[][] cases = {
            {"to", "15558675310", "body", "x", "must be an E.164 number"},
            {"to", TwilioStub.TO, "from", "whatsapp:+14155238886", "body", "x", "both be WhatsApp"},
            {"to", "whatsapp:" + TwilioStub.TO, "from", TwilioStub.FROM, "body", "x", "both be WhatsApp"},
            {
                "to",
                TwilioStub.TO,
                "from",
                TwilioStub.FROM,
                "messagingServiceSid",
                TwilioStub.MESSAGING_SERVICE_SID,
                "body",
                "x",
                "not both"
            },
            {"to", TwilioStub.TO, "messagingServiceSid", "MG1", "body", "x", "messagingServiceSid"},
            {"to", TwilioStub.TO, "nothing", "x", "unknown parameter 'nothing'"},
            {"to", TwilioStub.TO, "contentSid", TwilioStub.CONTENT_SID, "body", "x", "excludes 'body'"},
            {"to", TwilioStub.TO, "contentSid", "HX1", "contentVariables", "{}", "contentSid"},
            {"to", TwilioStub.TO, "contentSid", TwilioStub.CONTENT_SID, "contentVariables", "[1]", "JSON object"},
            {"to", TwilioStub.TO, "body", "x", "contentVariables", "{}", "needs 'contentSid'"},
            {"to", TwilioStub.TO, "nothing to send"},
            {"to", TwilioStub.TO, "mediaUrl", "ftp://example.com/a.png", "absolute http(s) URL"},
            {"to", TwilioStub.TO, "body", "x", "statusCallback", "/relative", "absolute http(s) URL"},
            {"to", TwilioStub.TO, "body", "x".repeat(1601), "at most 1600"},
        };
        for (String[] c : cases) {
            Object[] parameters = new Object[c.length - 1];
            System.arraycopy(c, 0, parameters, 0, parameters.length);
            assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, parameters))
                    .as(c[c.length - 1])
                    .isInstanceOf(TwilioException.class)
                    .hasMessageContaining(c[c.length - 1])
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("5558675310"));
        }
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isZero();
    }

    @Test
    void refusesToSendWithoutAnySender() {
        TwilioAccountConfig bare = new TwilioAccountConfig();
        bare.setAccountSid(TwilioStub.ACCOUNT_SID);
        bare.setAuthToken(TwilioStub.AUTH_TOKEN);
        TwilioAccountRegistry noSender = new TwilioAccountRegistry(Map.of("bare", bare), null);

        assertThatThrownBy(() -> TwilioAction.SEND_MESSAGE.execute(
                        noSender, Map.of("to", TwilioStub.TO, "body", "x"), Set.of(), true, name -> null))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("no sender");
    }

    // --- fetch ------------------------------------------------------------------------------

    @Test
    void fetchesTheStatusOfAMessage() {
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse()
                        .withBody(TwilioStub.messageJson("delivered", TwilioStub.TO, TwilioStub.FROM)
                                .replace("\"error_code\":null", "\"error_code\":30003")
                                .replace("\"price\":null", "\"price\":\"-0.00750\""))));

        Map<String, Object> result = run(TwilioAction.FETCH_MESSAGE, "messageSid", TwilioStub.MESSAGE_SID);

        assertThat(result)
                .containsEntry("status", "delivered")
                .containsEntry("errorCode", 30003L)
                .containsEntry("price", "-0.00750");
        TwilioStub.SERVER.verify(1, getRequestedFor(urlPathEqualTo(TwilioStub.MESSAGE_PATH)));
    }

    @Test
    void aMalformedMessageSidFailsBeforeTheRequest() {
        assertThatThrownBy(() -> run(TwilioAction.FETCH_MESSAGE, "messageSid", "../Accounts"))
                .hasMessageContaining("messageSid");
        assertThatThrownBy(() -> run(TwilioAction.FETCH_MESSAGE)).hasMessageContaining("'messageSid' is required");
    }

    // --- verify -----------------------------------------------------------------------------

    @Test
    void startsAVerificationOnTheDefaultServiceAndChannelSms() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                .willReturn(aResponse().withStatus(201).withBody(TwilioStub.verificationJson("pending", "sms"))));

        Map<String, Object> result = run(TwilioAction.VERIFY_START, "to", TwilioStub.TO, "locale", "pt-BR");

        assertThat(result)
                .containsEntry("verificationSid", TwilioStub.VERIFICATION_SID)
                .containsEntry("status", "pending")
                .containsEntry("channel", "sms")
                .doesNotContainKey("approved");
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                        .withRequestBody(equalTo("To=%2B15558675310&Channel=sms&Locale=pt-BR")));
    }

    @Test
    void startsAnEmailVerification() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                .willReturn(aResponse().withStatus(201).withBody(TwilioStub.verificationJson("pending", "email"))));

        run(TwilioAction.VERIFY_START, "to", "alice@example.com", "channel", "EMAIL");

        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                        .withRequestBody(equalTo("To=alice%40example.com&Channel=email")));
    }

    @Test
    void aCorrectCodeIsApprovedAndAWrongCodeIsPendingNotAnError() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .withRequestBody(equalTo("To=%2B15558675310&Code=123456"))
                .willReturn(aResponse().withBody(TwilioStub.verificationJson("approved", "sms"))));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .withRequestBody(equalTo("To=%2B15558675310&Code=000000"))
                .willReturn(aResponse().withBody(TwilioStub.verificationJson("pending", "sms"))));

        assertThat(run(TwilioAction.VERIFY_CHECK, "to", TwilioStub.TO, "code", "123456"))
                .containsEntry("approved", true)
                .containsEntry("status", "approved");
        assertThat(run(TwilioAction.VERIFY_CHECK, "to", TwilioStub.TO, "code", "000000"))
                .containsEntry("approved", false)
                .containsEntry("status", "pending");
    }

    @Test
    void aCodeCanBeCheckedByVerificationSid() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .willReturn(aResponse().withBody(TwilioStub.verificationJson("approved", "sms"))));

        run(TwilioAction.VERIFY_CHECK, "verificationSid", TwilioStub.VERIFICATION_SID, "code", "1234");

        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.CHECK_PATH))
                        .withRequestBody(equalTo("VerificationSid=" + TwilioStub.VERIFICATION_SID + "&Code=1234")));
    }

    @Test
    void invalidVerifyParametersFailBeforeAnyRequest() {
        assertThatThrownBy(() -> run(TwilioAction.VERIFY_START, "to", "whatsapp:" + TwilioStub.TO))
                .hasMessageContaining("'to' must be an E.164 number")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("5558675310"));
        assertThatThrownBy(() -> run(TwilioAction.VERIFY_START, "to", TwilioStub.TO, "channel", "pigeon"))
                .hasMessageContaining("'channel' must be one of");
        assertThatThrownBy(() -> run(TwilioAction.VERIFY_START, "to", "nobody", "channel", "email"))
                .hasMessageContaining("email address");
        assertThatThrownBy(() -> run(TwilioAction.VERIFY_START, "to", TwilioStub.TO, "verifyServiceSid", "VA1"))
                .hasMessageContaining("verifyServiceSid");
        assertThatThrownBy(() -> run(TwilioAction.VERIFY_CHECK, "to", TwilioStub.TO))
                .hasMessageContaining("'code' is required");
        assertThatThrownBy(() -> run(TwilioAction.VERIFY_CHECK, "to", TwilioStub.TO, "code", "12ab"))
                .hasMessageContaining("4 to 10 digits")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("12ab"));
        assertThatThrownBy(() -> run(TwilioAction.VERIFY_CHECK, "code", "1234"))
                .hasMessageContaining("exactly one of 'to' and 'verificationSid'");
        assertThatThrownBy(() -> run(
                        TwilioAction.VERIFY_CHECK,
                        "to",
                        TwilioStub.TO,
                        "verificationSid",
                        TwilioStub.VERIFICATION_SID,
                        "code",
                        "1234"))
                .hasMessageContaining("exactly one of");
        assertThat(requests(TwilioStub.VERIFICATIONS_PATH) + requests(TwilioStub.CHECK_PATH))
                .isZero();
    }

    @Test
    void anAccountWithoutVerifyServiceNeedsOneInTheCall() {
        TwilioAccountRegistry keyOnly = new TwilioAccountRegistry(Map.of("key", TwilioStub.key()), null);
        assertThatThrownBy(() -> TwilioAction.VERIFY_START.execute(
                        keyOnly, Map.of("to", TwilioStub.TO), Set.of(), true, name -> null))
                .hasMessageContaining("no Verify service");
    }

    // --- errors -----------------------------------------------------------------------------

    @Test
    void aTwilioErrorBecomesAnExceptionWithCodeAndNoFullNumber() {
        stubSend(
                400,
                TwilioStub.errorJson(
                        21211,
                        "The 'To' number +15558675310 is not a valid phone number. " + TwilioStub.AUTH_TOKEN,
                        400));

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOfSatisfying(TwilioApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(400);
                    assertThat(e.getTwilioCode()).isEqualTo(21211);
                    assertThat(e.getMoreInfo()).isEqualTo("https://www.twilio.com/docs/errors/21211");
                    assertThat(e.getMessage())
                            .contains("Twilio account 'main'", "sending a message", "HTTP 400", "Twilio error 21211")
                            .doesNotContain("5558675310")
                            .doesNotContain(TwilioStub.AUTH_TOKEN)
                            .contains("+*********10");
                });
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(1);
    }

    @Test
    void anAnswerThatIsNoTwilioErrorIsQuotedCutAndScrubbed() {
        stubSend(502, "<html>Bad gateway for " + TwilioStub.TO + " " + "x".repeat(500) + "</html>");

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOfSatisfying(TwilioApiException.class, e -> {
                    assertThat(e.getTwilioCode()).isNull();
                    assertThat(e.getHttpStatus()).isEqualTo(502);
                    assertThat(e.getMessage())
                            .contains("Bad gateway")
                            .doesNotContain("5558675310")
                            .hasSizeLessThan(500);
                });
    }

    @Test
    void aSuccessfulAnswerThatIsNoJsonObjectFailsLoudly() {
        stubSend(201, "created");

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("not a JSON object")
                .hasCauseInstanceOf(TwilioException.class);
    }

    @Test
    void aLostConnectionIsNotRetriedBecauseTwilioMayHaveSentTheMessage() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("cannot reach Twilio")
                .hasMessageContaining("not repeated");
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(1);
    }

    // --- retries ----------------------------------------------------------------------------

    @Test
    void aThrottledSendIsRepeatedAfterTheWaitTwilioAsksFor() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .inScenario("throttle")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "2")
                        .withBody(TwilioStub.errorJson(20429, "Too many requests", 429)))
                .willSetStateTo("second"));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .inScenario("throttle")
                .whenScenarioStateIs("second")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        Map<String, Object> result = run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x");

        assertThat(result).containsEntry("status", "queued");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(2);
    }

    @Test
    void throttlingThatLastsStopsAfterMaxRetries() {
        stubSend(429, TwilioStub.errorJson(20429, "Too many requests", 429));

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOfSatisfying(TwilioApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.getMessage()).contains("still failing after 2 retries");
                });
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(3);
        assertThat(sleeps).containsExactly(Duration.ofMillis(5), Duration.ofMillis(5));
    }

    @Test
    void anOversizedThrottleAnswerKeepsItsRetryClassification() {
        stubSend(429, "x".repeat(1024 * 1024 + 1));

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOfSatisfying(TwilioApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.getMessage()).contains("still failing after 2 retries");
                });
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(3);
        assertThat(sleeps).containsExactly(Duration.ofMillis(5), Duration.ofMillis(5));
    }

    @Test
    void aRetryAfterBeyondMaxRetryWaitFailsAtOnce() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "60")
                        .withBody(TwilioStub.errorJson(20429, "Too many requests", 429))));

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOfSatisfying(TwilioApiException.class, e -> {
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(60));
                    assertThat(e.getMessage()).contains("more than max-retry-wait");
                });
        assertThat(sleeps).isEmpty();
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(1);
    }

    @ParameterizedTest(name = "Retry-After {0}s with max-retry-wait 5s: waited out {1}")
    @CsvSource({"4, true", "5, true", "6, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .inScenario("boundary")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", Integer.toString(retryAfter))
                        .withBody(TwilioStub.errorJson(20429, "Too many requests", 429)))
                .willSetStateTo("second"));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .inScenario("boundary")
                .whenScenarioStateIs("second")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        if (waitedOut) {
            assertThat(run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                    .containsEntry("status", "queued");
            assertThat(sleeps).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                    .isInstanceOfSatisfying(
                            TwilioApiException.class,
                            e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(retryAfter)));
            assertThat(sleeps).isEmpty();
            assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(1);
        }
    }

    @ParameterizedTest(name = "max-call-duration {0}s, request-timeout 5s, Retry-After 6s: {1} wait(s)")
    @CsvSource({"5, 0", "10, 0", "13, 1", "16, 1", "19, 2"})
    void aRetryStartsOnlyWhenItCanFinishInsideMaxCallDuration(int maxCallSeconds, int expectedWaits) {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "6")
                        .withBody(TwilioStub.errorJson(20429, "Too many requests", 429))));
        TwilioAccountConfig config = TwilioStub.main();
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetryWait(Duration.ofSeconds(30));
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));
        registry = new TwilioAccountRegistry(Map.of("main", config), "main", sleeps::add);

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOfSatisfying(
                        TwilioApiException.class,
                        e -> assertThat(e.getMessage()).contains("max-call-duration"));

        // each retry adds 6s of waiting and needs one more request-timeout (5s) to be able to finish; the real time of
        // the attempts (a few ms) is why the limits sit two seconds above the sums 11, 17
        assertThat(sleeps).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(expectedWaits + 1);
    }

    @Test
    void verifyLimitAnswersWith429AreResultsAndNeverRetried() {
        // https://www.twilio.com/docs/api/errors/60202 : max check attempts reached
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withBody(TwilioStub.errorJson(60202, "Max check attempts reached", 429))));

        assertThatThrownBy(() -> run(TwilioAction.VERIFY_CHECK, "to", TwilioStub.TO, "code", "123456"))
                .isInstanceOfSatisfying(
                        TwilioApiException.class,
                        e -> assertThat(e.getTwilioCode()).isEqualTo(60202));
        assertThat(requests(TwilioStub.CHECK_PATH)).isEqualTo(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void aServerErrorOnASendIsNeverRepeated() {
        stubSend(503, TwilioStub.errorJson(20503, "Service unavailable", 503));

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOfSatisfying(
                        TwilioApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(503));
        assertThat(requests(TwilioStub.MESSAGES_PATH)).isEqualTo(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void aServerErrorOnAReadIsRepeatedUpToMaxRetries() {
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse().withStatus(500).withBody(TwilioStub.errorJson(20500, "Internal error", 500))));

        assertThatThrownBy(() -> run(TwilioAction.FETCH_MESSAGE, "messageSid", TwilioStub.MESSAGE_SID))
                .isInstanceOf(TwilioApiException.class);
        TwilioStub.SERVER.verify(3, getRequestedFor(urlPathEqualTo(TwilioStub.MESSAGE_PATH)));
    }

    @Test
    void redirectsAreNotFollowedSoCredentialsStayOnTheConfiguredHost() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "http://evil.invalid/steal")));

        assertThatThrownBy(() -> run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x"))
                .isInstanceOfSatisfying(
                        TwilioApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(302));
    }

    // --- BPMN errors ------------------------------------------------------------------------

    @Test
    void bpmnErrorOnTurnsASelectedStatusKindIntoABpmnError() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .willReturn(aResponse().withStatus(404).withBody(TwilioStub.errorJson(20404, "Not found", 404))));

        assertThatThrownBy(() -> run(
                        TwilioAction.VERIFY_CHECK, "to", TwilioStub.TO, "code", "123456", "bpmnErrorOn", "not-found"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("TWILIO_NOT_FOUND");
                    assertThat(e.getMessage()).contains("HTTP 404");
                    assertThat(e.getCause()).isInstanceOf(TwilioApiException.class);
                });
    }

    @Test
    void aTwilioCodeInBpmnErrorOnBeatsTheStatusKind() {
        stubSend(400, TwilioStub.errorJson(21610, "The message From/To pair violates a blacklist rule.", 400));

        assertThatThrownBy(() -> run(
                        TwilioAction.SEND_MESSAGE,
                        "to",
                        TwilioStub.TO,
                        "body",
                        "x",
                        "bpmnErrorOn",
                        "BAD_REQUEST, 21610"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("TWILIO_21610"));
        assertThatThrownBy(() ->
                        run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x", "bpmnErrorOn", "BAD_REQUEST"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("TWILIO_BAD_REQUEST"));
    }

    @Test
    void failuresThatAreNotSelectedStayExceptionsAndAuthenticationCanNeverBeABpmnError() {
        stubSend(401, TwilioStub.errorJson(20003, "Authenticate", 401));

        assertThatThrownBy(() -> run(
                        TwilioAction.SEND_MESSAGE,
                        "to",
                        TwilioStub.TO,
                        "body",
                        "x",
                        "bpmnErrorOn",
                        "BAD_REQUEST,21610"))
                .isInstanceOf(TwilioApiException.class);
        assertThatThrownBy(() ->
                        run(TwilioAction.SEND_MESSAGE, "to", TwilioStub.TO, "body", "x", "bpmnErrorOn", "UNAUTHORIZED"))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("unknown entry");
    }
}
