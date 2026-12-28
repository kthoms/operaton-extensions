/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** Round 1 (happy path) and rounds 2 and 3 (bad input, failures) of the outbound side, on a real embedded engine. */
class SendEngineTest extends AbstractWhatsappTest {

    private Map<String, Object> variables(String to) {
        Map<String, Object> v = new HashMap<>();
        v.put("to", to);
        v.put("template", null);
        v.put("language", null);
        v.put("bodyParameters", null);
        v.put("quickReplyPayloads", null);
        v.put("text", null);
        v.put("bpmnErrorOn", null);
        return v;
    }

    private ProcessInstance start(String process, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(process, variables);
    }

    // ---- round 1: happy path -------------------------------------------------------------------------------------

    @Test
    void templateWithParametersAndQuickReplyButtonsIsSentAndTheIdsAreReturned() {
        startEngine(config());
        deploy("wa-roundtrip.bpmn");
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.AAA", Fixtures.PHONE)));
        Map<String, Object> v = variables("+49 170 1234567".replace(" ", ""));
        v.put("template", "appointment_reminder");
        v.put("language", "en_US");
        v.put("bodyParameters", List.of("Ada", "Monday 10:00"));
        v.put("quickReplyPayloads", List.of("confirm", "cancel"));

        ProcessInstance instance = start("wa-roundtrip", v);

        wiremock.verify(postRequestedFor(urlEqualTo(SEND_PATH))
                .withHeader("Authorization", equalTo("Bearer " + ACCESS_TOKEN))
                .withHeader("Content-Type", containing("application/json"))
                .withRequestBody(equalToJson("""
                        {"messaging_product":"whatsapp","recipient_type":"individual","to":"491701234567",
                         "type":"template","template":{"name":"appointment_reminder","language":{"code":"en_US"},
                         "components":[
                           {"type":"body","parameters":[{"type":"text","text":"Ada"},{"type":"text","text":"Monday 10:00"}]},
                           {"type":"button","sub_type":"quick_reply","index":"0","parameters":[{"type":"payload","payload":"confirm"}]},
                           {"type":"button","sub_type":"quick_reply","index":"1","parameters":[{"type":"payload","payload":"cancel"}]}]}}
                        """, false, false)));
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "whatsappMessageId"))
                .isEqualTo("wamid.AAA");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "whatsappContact"))
                .isEqualTo(Fixtures.PHONE);
    }

    @Test
    void textMessageInsideTheCustomerServiceWindowIsSent() {
        startEngine(config());
        deploy("wa-roundtrip.bpmn");
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.TEXT", Fixtures.PHONE)));
        Map<String, Object> v = variables(Fixtures.PHONE);
        v.put("text", "Your appointment is confirmed.");

        ProcessInstance instance = start("wa-roundtrip", v);

        wiremock.verify(postRequestedFor(urlEqualTo(SEND_PATH)).withRequestBody(equalToJson("""
                        {"messaging_product":"whatsapp","recipient_type":"individual","to":"491701234567","type":"text",
                         "text":{"preview_url":false,"body":"Your appointment is confirmed."}}
                        """, false, false)));
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "whatsappMessageId"))
                .isEqualTo("wamid.TEXT");
    }

    @Test
    void delegateSetsPrefixedResultVariables() {
        startEngine(config());
        deploy("wa-delegate-plain.bpmn");
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.DEL", Fixtures.PHONE)));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("wa-delegate-plain", Map.of("to", "491701234567", "template", "hello"));

        String id = engine.getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("waMessageId")
                        .singleResult()
                        .getValue())
                .isEqualTo("wamid.DEL");
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("waRecipient")
                        .singleResult()
                        .getValue())
                .isEqualTo(Fixtures.PHONE);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("waMessageStatus")
                        .singleResult()
                        .getValue())
                .isEqualTo("accepted");
        wiremock.verify(postRequestedFor(urlEqualTo(SEND_PATH))
                .withRequestBody(equalToJson(
                        "{\"template\":{\"name\":\"hello\",\"language\":{\"code\":\"en_US\"}}}", true, true)));
    }

    @Test
    void anAcceptedSendWhoseAnswerCannotBeReadCompletesTheStepAndLeavesTheIdsNull() {
        startEngine(config());
        deploy("wa-roundtrip.bpmn");
        wiremock.stubFor(sendRequest().willReturn(aResponse().withStatus(200).withBody("{\"unexpected\":true}")));
        Map<String, Object> v = variables(Fixtures.PHONE);
        v.put("text", "hello");

        ProcessInstance instance = start("wa-roundtrip", v);

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "whatsappMessageId"))
                .isNull();
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    // ---- round 2: bad input ---------------------------------------------------------------------------------------

    private void assertRejected(Map<String, Object> v, String messageFragment) {
        assertThatThrownBy(() -> start("wa-roundtrip", v))
                .isInstanceOf(RuntimeException.class)
                .hasStackTraceContaining(messageFragment);
        wiremock.verify(0, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void invalidParametersAreRejectedBeforeAnyCall() {
        startEngine(config());
        deploy("wa-roundtrip.bpmn");

        assertRejected(variables(null), "Parameter 'to' is required");
        assertRejected(variables("0049-170"), "international format");

        Map<String, Object> neither = variables(Fixtures.PHONE);
        assertRejected(neither, "Exactly one of the parameters 'template'");

        Map<String, Object> both = variables(Fixtures.PHONE);
        both.put("text", "x");
        both.put("template", "t");
        both.put("language", "en");
        assertRejected(both, "Exactly one of the parameters 'template'");

        Map<String, Object> noLanguage = variables(Fixtures.PHONE);
        noLanguage.put("template", "t");
        assertRejected(noLanguage, "Parameter 'language' is required");

        Map<String, Object> badTemplate = variables(Fixtures.PHONE);
        badTemplate.put("template", "Bad Name!");
        badTemplate.put("language", "en");
        assertRejected(badTemplate, "template name");

        Map<String, Object> notList = variables(Fixtures.PHONE);
        notList.put("template", "t");
        notList.put("language", "en");
        notList.put("bodyParameters", "Ada");
        assertRejected(notList, "must be a list of texts");

        Map<String, Object> textWithLanguage = variables(Fixtures.PHONE);
        textWithLanguage.put("text", "x");
        textWithLanguage.put("language", "en");
        assertRejected(textWithLanguage, "does not apply");

        Map<String, Object> badKind = variables(Fixtures.PHONE);
        badKind.put("text", "x");
        badKind.put("bpmnErrorOn", "rate_limited");
        assertRejected(badKind, "is retryable");

        Map<String, Object> unknownKind = variables(Fixtures.PHONE);
        unknownKind.put("text", "x");
        unknownKind.put("bpmnErrorOn", "nope");
        assertRejected(unknownKind, "Unknown bpmnErrorOn value 'nope'");
    }

    @Test
    void textLengthBoundary() {
        startEngine(config());
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.MAX", Fixtures.PHONE)));
        WhatsappAccount account = plugin.getAccount();
        assertThat(WhatsappActions.execute(
                                account, Map.of("to", Fixtures.PHONE, "text", "x".repeat(4096)), true, Set.of())
                        .get("messageId"))
                .isEqualTo("wamid.MAX");
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));

        assertThatThrownBy(() -> WhatsappActions.execute(
                        account, Map.of("to", Fixtures.PHONE, "text", "x".repeat(4097)), true, Set.of()))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("has 4097 characters");
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void unknownConnectorParameterIsRejectedButTheDelegateIgnoresOtherLocals() {
        startEngine(config());
        WhatsappAccount account = plugin.getAccount();
        assertThatThrownBy(() -> WhatsappActions.execute(
                        account, Map.of("to", Fixtures.PHONE, "text", "x", "tokn", "y"), true, Set.of()))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("Unknown WhatsApp Business parameter 'tokn'");
    }

    @Test
    void delegateRefusesACredentialNamedLocalVariableWithoutEchoingItsValue() {
        startEngine(config());
        deploy("wa-delegate.bpmn");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "wa-delegate",
                                Map.of("to", Fixtures.PHONE, "text", "x", "accessTokenLocal", "super-secret-value")))
                .isInstanceOf(RuntimeException.class)
                .hasStackTraceContaining("the local variable 'accessToken' is refused as input")
                .satisfies(e -> assertThat(e.toString() + e.getCause()).doesNotContain("super-secret-value"));
        wiremock.verify(0, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void theAccessTokenNeverAppearsInAnErrorMessageOrAToString() {
        startEngine(config());
        wiremock.stubFor(sendRequest()
                .willReturn(graphError(400, 100, "Invalid parameter " + ACCESS_TOKEN + " and " + APP_SECRET)));

        assertThatThrownBy(() -> WhatsappActions.execute(
                        plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of()))
                .isInstanceOf(WhatsappApiException.class)
                .satisfies(e ->
                        assertThat(e.getMessage()).doesNotContain(ACCESS_TOKEN).doesNotContain(APP_SECRET))
                .hasMessageContaining("INVALID_REQUEST")
                .hasMessageContaining("fbtrace_id A1b2C3");
        assertThat(config().toString())
                .doesNotContain(ACCESS_TOKEN)
                .doesNotContain(APP_SECRET)
                .doesNotContain(VERIFY_TOKEN);
    }

    @Test
    void idempotencyKeyReusedForADifferentMessageFails() {
        startEngine(config());
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.K", Fixtures.PHONE)));
        WhatsappAccount account = plugin.getAccount();
        Map<String, Object> first = Map.of("to", Fixtures.PHONE, "text", "one", "idempotencyKey", "k1");
        assertThat(WhatsappActions.execute(account, first, true, Set.of()).get("messageId"))
                .isEqualTo("wamid.K");
        // the same key and message: nothing is sent again, the confirmation is returned
        assertThat(WhatsappActions.execute(account, first, true, Set.of()).get("messageId"))
                .isEqualTo("wamid.K");
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));

        assertThatThrownBy(() -> WhatsappActions.execute(
                        account, Map.of("to", Fixtures.PHONE, "text", "two", "idempotencyKey", "k1"), true, Set.of()))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("already used for a different message");
    }

    /** SEC R2: a caller-supplied key (it may hold a phone number) is neither logged nor quoted in the exception. */
    @Test
    void aCallerSuppliedIdempotencyKeyIsNeverLoggedOrQuoted() {
        startEngine(config());
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.L", Fixtures.PHONE)));
        WhatsappAccount account = plugin.getAccount();
        String key = "confirm-+4915112345678";
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(WhatsappAccount.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        ch.qos.logback.classic.Level before = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.INFO);
        logger.addAppender(appender);
        try {
            Map<String, Object> first = Map.of("to", Fixtures.PHONE, "text", "one", "idempotencyKey", key);
            WhatsappActions.execute(account, first, true, Set.of());
            WhatsappActions.execute(account, first, true, Set.of());
            assertThat(appender.list).isNotEmpty();
            assertThat(appender.list)
                    .allSatisfy(e -> assertThat(e.getFormattedMessage())
                            .doesNotContain(key)
                            .doesNotContain("4915112345678"));
            assertThatThrownBy(() -> WhatsappActions.execute(
                            account,
                            Map.of("to", Fixtures.PHONE, "text", "two", "idempotencyKey", key),
                            true,
                            Set.of()))
                    .isInstanceOf(WhatsappBusinessException.class)
                    .hasMessageContaining("SHA-256 prefix")
                    .hasMessageNotContaining(key)
                    .hasMessageNotContaining("4915112345678");
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
    }

    @Test
    void connectorOutsideACommandFailsWithAClearMessage() {
        assertThatThrownBy(WhatsappAccount::current)
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("inside a process engine command");
    }

    // ---- round 3: failures ----------------------------------------------------------------------------------------

    private WhatsappBusinessConfig fast() {
        WhatsappBusinessConfig config = config();
        config.setRequestTimeout(Duration.ofMillis(800));
        config.setMaxCallDuration(Duration.ofSeconds(5));
        config.setRetryDelay(Duration.ZERO);
        return config;
    }

    private WhatsappApiException sendText() {
        Throwable t = catchThrowable(() -> WhatsappActions.execute(
                plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of()));
        assertThat(t).isInstanceOf(WhatsappApiException.class);
        return (WhatsappApiException) t;
    }

    @Test
    void rateLimitIsRetriedHonouringRetryAfterThenSucceeds() {
        startEngine(fast());
        wiremock.stubFor(sendRequest()
                .inScenario("rate")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(graphError(429, 130429, "Rate limit hit").withHeader("Retry-After", "0"))
                .willSetStateTo("second"));
        wiremock.stubFor(sendRequest()
                .inScenario("rate")
                .whenScenarioStateIs("second")
                .willReturn(accepted("wamid.RETRIED", Fixtures.PHONE)));

        Map<String, Object> result =
                WhatsappActions.execute(plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of());

        assertThat(result.get("messageId")).isEqualTo("wamid.RETRIED");
        wiremock.verify(2, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void rateLimitAskingForMoreThanMaxRetryWaitFailsAtOnceAtTheBoundary() {
        WhatsappBusinessConfig config = fast();
        config.setMaxRetryWait(Duration.ofSeconds(2));
        startEngine(config);
        // exactly max-retry-wait is waited for (0 retries allowed after it), one second more fails at once
        wiremock.stubFor(
                sendRequest().willReturn(graphError(429, 130429, "slow down").withHeader("Retry-After", "3")));

        WhatsappApiException e = sendText();

        assertThat(e.kind()).isEqualTo(WhatsappErrorKind.RATE_LIMITED);
        assertThat(e.retryable()).isTrue();
        assertThat(e.getMessage()).contains("more than max-retry-wait PT2S");
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    // ---- Retry-After as an HTTP date, and unusable values (CFG-11) ------------------------------------------------

    private static String httpDateIn(Duration ahead) {
        return java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plus(ahead));
    }

    private WhatsappApiException sendWith(WhatsappBusinessConfig config, List<Duration> slept) {
        WhatsappClient client = new WhatsappClient(config, slept::add);
        Throwable t = catchThrowable(() -> client.send(Map.of(
                "messaging_product", "whatsapp", "to", Fixtures.PHONE, "type", "text", "text", Map.of("body", "x"))));
        assertThat(t).isInstanceOf(WhatsappApiException.class);
        return (WhatsappApiException) t;
    }

    @Test
    void retryAfterAsAnHttpDateOverMaxRetryWaitFailsAtOnce() {
        WhatsappBusinessConfig config = fast();
        config.setMaxRetryWait(Duration.ofSeconds(1));
        wiremock.stubFor(sendRequest()
                .willReturn(graphError(429, 130429, "slow down")
                        .withHeader("Retry-After", httpDateIn(Duration.ofSeconds(30)))));
        List<Duration> slept = new java.util.ArrayList<>();

        WhatsappApiException e = sendWith(config, slept);

        assertThat(e.kind()).isEqualTo(WhatsappErrorKind.RATE_LIMITED);
        assertThat(e.getMessage()).contains("more than max-retry-wait PT1S");
        assertThat(slept).isEmpty();
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void retryAfterAsAnHttpDateWithinMaxRetryWaitIsWaitedFor() {
        WhatsappBusinessConfig config = fast();
        config.setMaxRetryWait(Duration.ofSeconds(60));
        config.setMaxCallDuration(Duration.ofMinutes(5));
        wiremock.stubFor(sendRequest()
                .inScenario("date")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(graphError(429, 130429, "slow down")
                        .withHeader("Retry-After", httpDateIn(Duration.ofSeconds(20))))
                .willSetStateTo("second"));
        wiremock.stubFor(sendRequest()
                .inScenario("date")
                .whenScenarioStateIs("second")
                .willReturn(accepted("wamid.DATE", Fixtures.PHONE)));
        List<Duration> slept = new java.util.ArrayList<>();

        SendResult result = new WhatsappClient(config, slept::add)
                .send(Map.of(
                        "messaging_product",
                        "whatsapp",
                        "to",
                        Fixtures.PHONE,
                        "type",
                        "text",
                        "text",
                        Map.of("body", "x")));

        assertThat(result.messageId()).isEqualTo("wamid.DATE");
        assertThat(slept).hasSize(1);
        assertThat(slept.get(0)).isBetween(Duration.ofSeconds(15), Duration.ofSeconds(20));
        wiremock.verify(2, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void retryAfterInThePastOrUnusableIsWarnedAndUsesRetryDelay() {
        WhatsappBusinessConfig config = fast();
        config.setRetryDelay(Duration.ofMillis(7));
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(WhatsappClient.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (String garbage : new String[] {"soon", "-5"}) {
                appender.list.clear();
                wiremock.resetAll();
                wiremock.stubFor(sendRequest()
                        .inScenario("garbage-" + garbage)
                        .whenScenarioStateIs(Scenario.STARTED)
                        .willReturn(graphError(429, 130429, "slow down").withHeader("Retry-After", garbage))
                        .willSetStateTo("second"));
                wiremock.stubFor(sendRequest()
                        .inScenario("garbage-" + garbage)
                        .whenScenarioStateIs("second")
                        .willReturn(accepted("wamid.G", Fixtures.PHONE)));
                List<Duration> slept = new java.util.ArrayList<>();

                SendResult result = new WhatsappClient(config, slept::add)
                        .send(Map.of(
                                "messaging_product",
                                "whatsapp",
                                "to",
                                Fixtures.PHONE,
                                "type",
                                "text",
                                "text",
                                Map.of("body", "x")));

                assertThat(result.messageId()).isEqualTo("wamid.G");
                assertThat(slept).as(garbage).containsExactly(Duration.ofMillis(7));
                assertThat(appender.list)
                        .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN
                                && e.getFormattedMessage().contains("Retry-After"))
                        .as(garbage)
                        .hasSize(1);
            }

            // a date in the past is zero, not an error and not retry-delay
            appender.list.clear();
            wiremock.resetAll();
            wiremock.stubFor(sendRequest()
                    .inScenario("past")
                    .whenScenarioStateIs(Scenario.STARTED)
                    .willReturn(graphError(429, 130429, "slow down")
                            .withHeader("Retry-After", httpDateIn(Duration.ofSeconds(-60))))
                    .willSetStateTo("second"));
            wiremock.stubFor(sendRequest()
                    .inScenario("past")
                    .whenScenarioStateIs("second")
                    .willReturn(accepted("wamid.P", Fixtures.PHONE)));
            List<Duration> slept = new java.util.ArrayList<>();
            new WhatsappClient(config, slept::add)
                    .send(Map.of(
                            "messaging_product",
                            "whatsapp",
                            "to",
                            Fixtures.PHONE,
                            "type",
                            "text",
                            "text",
                            Map.of("body", "x")));
            assertThat(slept).containsExactly(Duration.ZERO);
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void persistentRateLimitFailsAfterMaxRetries() {
        WhatsappBusinessConfig config = fast();
        config.setMaxRetries(2);
        startEngine(config);
        wiremock.stubFor(
                sendRequest().willReturn(graphError(429, 130429, "slow down").withHeader("Retry-After", "0")));

        WhatsappApiException e = sendText();

        assertThat(e.getMessage()).contains("still rate limited after 2 retries");
        wiremock.verify(3, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void everyThrottlingCodeIsRetriedInsideTheCallBecauseTheMessageWasNotAccepted() {
        startEngine(fast());
        // Meta's error reference: these limits are reached before the message is sent, so repeating the call is safe
        int[][] throttling = {{400, 4}, {400, 80007}, {429, 130429}, {400, 131048}, {400, 131056}, {429, 0}};
        for (int[] row : throttling) {
            wiremock.resetAll();
            String scenario = "throttle-" + row[0] + "-" + row[1];
            wiremock.stubFor(sendRequest()
                    .inScenario(scenario)
                    .whenScenarioStateIs(Scenario.STARTED)
                    .willReturn(graphError(row[0], row[1], "throttled").withHeader("Retry-After", "0"))
                    .willSetStateTo("accepting"));
            wiremock.stubFor(sendRequest()
                    .inScenario(scenario)
                    .whenScenarioStateIs("accepting")
                    .willReturn(accepted("wamid.AFTER" + row[1], Fixtures.PHONE)));

            Map<String, Object> result = WhatsappActions.execute(
                    plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of());

            assertThat(result.get("messageId")).as("code %s", row[1]).isEqualTo("wamid.AFTER" + row[1]);
            wiremock.verify(2, postRequestedFor(urlEqualTo(SEND_PATH)));
        }
    }

    @Test
    void aThrottlingCodeAskingForMoreThanMaxRetryWaitFailsAtOnceAndOtherCodesAreNeverRetried() {
        WhatsappBusinessConfig config = fast();
        config.setMaxRetryWait(Duration.ofSeconds(2));
        startEngine(config);
        wiremock.stubFor(sendRequest()
                .willReturn(graphError(400, 131056, "pair rate limit").withHeader("Retry-After", "3")));
        WhatsappApiException throttled = sendText();
        assertThat(throttled.kind()).isEqualTo(WhatsappErrorKind.RATE_LIMITED);
        assertThat(throttled.getMessage()).contains("more than max-retry-wait PT2S");
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));

        // a persistent throttling code stops after max-retries (2 retries, 3 requests)
        wiremock.resetAll();
        wiremock.stubFor(
                sendRequest().willReturn(graphError(400, 130429, "throughput").withHeader("Retry-After", "0")));
        assertThat(sendText().getMessage()).contains("still rate limited after 2 retries");
        wiremock.verify(3, postRequestedFor(urlEqualTo(SEND_PATH)));

        // an invalid request, a recipient error and a server error are not retried
        for (int[] row : new int[][] {{400, 100}, {400, 131026}, {500, 1}, {401, 190}}) {
            wiremock.resetAll();
            wiremock.stubFor(sendRequest().willReturn(graphError(row[0], row[1], "no")));
            sendText();
            wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
        }
    }

    @Test
    void aRedirectOfTheGraphApiIsNotFollowedSoTheAccessTokenNeverReachesAnotherHost() {
        WireMockServer elsewhere = TestSupport.startServer();
        elsewhere.start();
        try {
            elsewhere.stubFor(any(anyUrl()).willReturn(accepted("wamid.STOLEN", Fixtures.PHONE)));
            startEngine(fast());
            for (int status : new int[] {301, 302, 303, 307, 308}) {
                wiremock.resetAll();
                wiremock.stubFor(sendRequest()
                        .willReturn(aResponse()
                                .withStatus(status)
                                .withHeader("Location", "http://127.0.0.1:" + elsewhere.port() + "/collect")));

                WhatsappApiException e = sendText();

                assertThat(e.httpStatus()).isEqualTo(status);
                assertThat(e.kind()).isEqualTo(WhatsappErrorKind.OTHER);
                wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
                assertThat(elsewhere.getAllServeEvents())
                        .as("the redirect target of a %s", status)
                        .isEmpty();
            }
        } finally {
            elsewhere.stop();
        }
    }

    @Test
    void serverErrorIsNotRetriedInsideTheCallBecauseTheMessageMayHaveBeenAccepted() {
        startEngine(fast());
        wiremock.stubFor(sendRequest().willReturn(graphError(503, 2, "Service temporarily unavailable")));

        WhatsappApiException e = sendText();

        assertThat(e.kind()).isEqualTo(WhatsappErrorKind.TEMPORARY);
        assertThat(e.retryable()).isTrue();
        assertThat(e.httpStatus()).isEqualTo(503);
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void errorCodesAreMappedToKinds() {
        startEngine(fast());
        Object[][] table = {
            {400, 100, WhatsappErrorKind.INVALID_REQUEST},
            {401, 190, WhatsappErrorKind.AUTHENTICATION},
            {400, 131030, WhatsappErrorKind.RECIPIENT},
            {400, 131026, WhatsappErrorKind.RECIPIENT},
            {400, 131047, WhatsappErrorKind.OUTSIDE_WINDOW},
            {400, 132001, WhatsappErrorKind.TEMPLATE},
            {400, 132000, WhatsappErrorKind.TEMPLATE},
            {400, 4, WhatsappErrorKind.RATE_LIMITED},
            {500, 1, WhatsappErrorKind.TEMPORARY},
            {400, 9999999, WhatsappErrorKind.INVALID_REQUEST},
            {418, 9999999, WhatsappErrorKind.OTHER},
        };
        for (Object[] row : table) {
            wiremock.resetAll();
            int code = (Integer) row[1];
            // a throttling code is retried inside the call (here Retry-After 0, so quickly) and then fails with its
            // kind;
            // every other code fails at once
            wiremock.stubFor(sendRequest()
                    .willReturn(graphError((Integer) row[0], code, "err").withHeader("Retry-After", "0")));
            WhatsappApiException e = sendText();
            assertThat(e.kind()).as("code %s", code).isEqualTo(row[2]);
            assertThat(e.graphCode()).isEqualTo(code);
        }
    }

    @Test
    void nonRetryableKindBecomesABpmnErrorThatABoundaryEventCatches() {
        startEngine(config());
        deploy("wa-bpmn-error.bpmn");
        wiremock.stubFor(sendRequest().willReturn(graphError(400, 131047, "Re-engagement message")));
        Map<String, Object> v = variables(Fixtures.PHONE);
        v.put("text", "late hello");
        v.put("bpmnErrorOn", "outside_window");

        ProcessInstance instance = start("wa-bpmn-error", v);

        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("useTemplate");
    }

    @Test
    void sameErrorWithoutBpmnErrorOnFailsTheStepWithContext() {
        startEngine(config());
        deploy("wa-bpmn-error.bpmn");
        wiremock.stubFor(sendRequest().willReturn(graphError(400, 131047, "Re-engagement message")));
        Map<String, Object> v = variables(Fixtures.PHONE);
        v.put("text", "late hello");

        assertThatThrownBy(() -> start("wa-bpmn-error", v))
                .isInstanceOf(RuntimeException.class)
                .hasStackTraceContaining("OUTSIDE_WINDOW")
                .hasStackTraceContaining("Re-engagement message");
    }

    @Test
    void aServerThatStallsLongerThanTheRequestTimeoutFailsTheCallWithinTheBound() {
        startEngine(fast());
        wiremock.stubFor(
                sendRequest().willReturn(accepted("wamid.SLOW", Fixtures.PHONE).withFixedDelay(3000)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> WhatsappActions.execute(
                        plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of()))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("Cannot call WhatsApp Business: HttpTimeoutException");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));
    }

    @Test
    void aBodyThatDribblesInPastTheDeadlineFailsTheCallWithinTheBound() {
        startEngine(fast());
        wiremock.stubFor(sendRequest()
                .willReturn(accepted("wamid.DRIBBLE", Fixtures.PHONE).withChunkedDribbleDelay(20, 3000)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> WhatsappActions.execute(
                        plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of()))
                .isInstanceOf(WhatsappBusinessException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));
    }

    @Test
    void aSuccessAnswerOneByteOverTheCapIsAConfirmationWithoutIdsAndAnErrorAnswerOverTheCapFails() {
        startEngine(fast());
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(WhatsappClient.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String padding = "x".repeat(WhatsappClient.MAX_RESPONSE_BYTES + 1);
            wiremock.stubFor(
                    sendRequest().willReturn(aResponse().withStatus(200).withBody(padding)));

            // ERR-9: WhatsApp accepted the message, so the step succeeds (a failure would be retried and send again)
            Map<String, Object> result = WhatsappActions.execute(
                    plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of());
            assertThat(result.get("messageId")).isNull();
            assertThat(result.get("recipient")).isNull();
            assertThat(result.get("messageStatus")).isNull();
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .hasSize(1)
                    .allSatisfy(e -> assertThat(e.getFormattedMessage())
                            .contains("accepted a send (HTTP 200)")
                            .contains("larger than " + WhatsappClient.MAX_RESPONSE_BYTES));
            wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));

            wiremock.resetAll();
            wiremock.stubFor(
                    sendRequest().willReturn(aResponse().withStatus(400).withBody(padding)));
            assertThatThrownBy(() -> WhatsappActions.execute(
                            plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of()))
                    .isInstanceOf(WhatsappBusinessException.class)
                    .hasMessageContaining("larger than " + WhatsappClient.MAX_RESPONSE_BYTES);

            wiremock.resetAll();
            wiremock.stubFor(sendRequest()
                    .willReturn(aResponse().withStatus(200).withBody("x".repeat(WhatsappClient.MAX_RESPONSE_BYTES))));
            // at the cap: read, not JSON, so the (accepted) answer has no id: unreadable confirmation, nulls
            assertThat(WhatsappActions.execute(
                                    plugin.getAccount(), Map.of("to", Fixtures.PHONE, "text", "x"), true, Set.of())
                            .get("messageId"))
                    .isNull();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aTransientFailureLeavesAnIncidentAfterTheRetriesAreUsedUp() {
        startEngine(config());
        deploy("wa-async-send.bpmn");
        wiremock.stubFor(sendRequest().willReturn(graphError(500, 1, "unknown error")));
        Map<String, Object> v = variables(Fixtures.PHONE);
        v.put("text", "hello");
        ProcessInstance instance = start("wa-async-send", v);

        for (int attempt = 0; attempt < 3; attempt++) {
            Job job = engine.getManagementService()
                    .createJobQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                    .hasStackTraceContaining("TEMPORARY");
        }

        assertThat(engine.getRuntimeService()
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aRetriedJobDoesNotSendTheMessageASecondTime() {
        startEngine(config());
        deploy("wa-async-send.bpmn");
        FailOnceDelegate.CALLS.set(0);
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.ONCE", Fixtures.PHONE)));
        Map<String, Object> v = variables(Fixtures.PHONE);
        v.put("text", "hello");
        ProcessInstance instance = start("wa-async-send", v);

        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("simulated failure after the send");
        Job retry = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(retry.getRetries()).isEqualTo(2);
        engine.getManagementService().executeJob(retry.getId());

        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
    }
}
