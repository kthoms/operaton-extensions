/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Rounds 1 to 3 of the client against WireMock: the happy paths, bad input and provider failures. */
class N8nClientTest {

    static WireMockServer server;
    final List<Duration> sleeps = new ArrayList<>();

    @BeforeAll
    static void startServer() {
        server = TestSupport.startServer();
    }

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        sleeps.clear();
    }

    private N8nConfig config() {
        N8nConfig config = TestN8nConfig.config();
        config.setBaseUrl(TestSupport.baseUrl(server));
        return config;
    }

    private N8nClient client(N8nConfig config) {
        config = config.copy();
        config.validate();
        return new N8nClient(config, sleeps::add, Clock.systemUTC());
    }

    private N8nClient client() {
        return client(config());
    }

    private static Map<String, Object> params(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static final JobContext JOB = new JobContext("pi-1", "bk-1", "pi-1:task-1");

    // ---- round 1: happy path

    @Test
    void triggerPostsTheEnvelopeToTheProductionWebhookWithTheIdempotencyHeader() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(
                        aResponse().withStatus(200).withBody("{\"executionId\":\"4711\",\"message\":\"started\"}")));

        Map<String, Object> result = client().execute(
                        params("operation", "trigger", "webhook", "onboarding", "payload", Map.of("employee", "alice")),
                        JOB);

        assertThat(result).containsEntry("statusCode", "200").containsEntry("executionId", "4711");
        assertThat(result).doesNotContainKey("response");
        server.verify(
                1,
                postRequestedFor(urlEqualTo("/webhook/onboarding-abc"))
                        .withHeader("Idempotency-Key", equalTo("pi-1:task-1"))
                        .withHeader(TestN8nConfig.WEBHOOK_HEADER, equalTo(TestN8nConfig.WEBHOOK_TOKEN))
                        .withHeader("Content-Type", equalTo("application/json"))
                        .withRequestBody(matchingJsonPath("$.idempotencyKey", equalTo("pi-1:task-1")))
                        .withRequestBody(matchingJsonPath("$.processInstanceId", equalTo("pi-1")))
                        .withRequestBody(matchingJsonPath("$.businessKey", equalTo("bk-1")))
                        .withRequestBody(matchingJsonPath("$.data.employee", equalTo("alice"))));
    }

    @Test
    void theTestFlagUsesTheTestWebhookPathAndANestedPath() {
        server.stubFor(post(urlEqualTo("/webhook-test/team/audit"))
                .willReturn(aResponse().withStatus(200)));

        Map<String, Object> result =
                client().execute(params("operation", "trigger", "webhook", "audit", "test", "true"), JOB);

        assertThat(result).containsEntry("statusCode", "200");
        server.verify(1, postRequestedFor(urlEqualTo("/webhook-test/team/audit")));
    }

    @Test
    void includeResponseReturnsTheRawAnswerText() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody("{\"accounts\":[\"mail\",\"chat\"]}")));

        Map<String, Object> result =
                client().execute(params("operation", "trigger", "webhook", "onboarding", "includeResponse", true), JOB);

        assertThat(result).containsEntry("response", "{\"accounts\":[\"mail\",\"chat\"]}");
    }

    @Test
    void anExplicitIdempotencyKeyWinsAndIsTheOnlyOneOutsideAProcess() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200)));

        client().execute(
                        params("operation", "trigger", "webhook", "onboarding", "idempotencyKey", "my-key-7"),
                        JobContext.NONE);

        server.verify(
                1,
                postRequestedFor(urlEqualTo("/webhook/onboarding-abc"))
                        .withHeader("Idempotency-Key", equalTo("my-key-7")));
        assertThatThrownBy(() ->
                        client().execute(params("operation", "trigger", "webhook", "onboarding"), JobContext.NONE))
                .isInstanceOf(N8nException.class)
                .hasMessageContaining("idempotencyKey");
    }

    @Test
    void getExecutionSendsTheApiKeyAndReadsTheStatusAndTheData() {
        server.stubFor(
                get(urlPathEqualTo("/api/v1/executions/4711"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withBody(
                                                "{\"id\":4711,\"finished\":true,\"status\":\"success\",\"mode\":\"webhook\","
                                                        + "\"workflowId\":\"wf1\",\"startedAt\":\"2026-01-01T10:00:00.000Z\","
                                                        + "\"stoppedAt\":\"2026-01-01T10:00:02.000Z\",\"data\":{\"resultData\":{\"ok\":true}}}")));

        Map<String, Object> result = client().execute(
                        params("operation", "get-execution", "executionId", "4711", "includeData", "true"), JOB);

        assertThat(result)
                .containsEntry("statusCode", "200")
                .containsEntry("executionId", "4711")
                .containsEntry("executionStatus", "success")
                .containsEntry("finished", "true")
                .containsEntry("workflowId", "wf1")
                .containsEntry("mode", "webhook")
                .containsEntry("startedAt", "2026-01-01T10:00:00.000Z")
                .containsEntry("stoppedAt", "2026-01-01T10:00:02.000Z")
                .containsEntry("data", "{\"resultData\":{\"ok\":true}}");
        server.verify(
                1,
                getRequestedFor(urlPathEqualTo("/api/v1/executions/4711"))
                        .withQueryParam("includeData", equalTo("true"))
                        .withHeader("X-N8N-API-KEY", equalTo(TestN8nConfig.API_KEY)));
    }

    @Test
    void getExecutionWithoutIncludeDataLeavesTheDataOut() {
        server.stubFor(get(urlPathEqualTo("/api/v1/executions/9"))
                .willReturn(
                        aResponse().withStatus(200).withBody("{\"id\":9,\"finished\":false,\"status\":\"running\"}")));

        Map<String, Object> result = client().execute(params("operation", "get-execution", "executionId", "9"), JOB);

        assertThat(result).containsEntry("executionStatus", "running").containsEntry("finished", "false");
        assertThat(result).doesNotContainKey("data");
        server.verify(getRequestedFor(urlPathEqualTo("/api/v1/executions/9"))
                .withQueryParam("includeData", equalTo("false")));
    }

    @Test
    void theDerivedKeyOfTheJobContextIsSentVerbatim() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200)));

        client().execute(
                        params("operation", "trigger", "webhook", "onboarding"),
                        new JobContext("pi-1", null, "n8n:42:pi-1:proc#0/task-1:1"));

        server.verify(
                1,
                postRequestedFor(urlEqualTo("/webhook/onboarding-abc"))
                        .withHeader("Idempotency-Key", equalTo("n8n:42:pi-1:proc#0/task-1:1"))
                        .withRequestBody(matchingJsonPath("$.idempotencyKey", equalTo("n8n:42:pi-1:proc#0/task-1:1"))));
    }

    // ---- round 2: bad input

    @Test
    void badInputFailsBeforeAnyRequest() {
        N8nClient client = client();
        assertThatThrownBy(() -> client.execute(params(), JOB)).hasMessageContaining("'operation' is required");
        assertThatThrownBy(() -> client.execute(params("operation", "delete"), JOB))
                .hasMessageContaining("unknown operation 'delete'");
        assertThatThrownBy(() -> client.execute(params("operation", "trigger"), JOB))
                .hasMessageContaining("'webhook' is required");
        assertThatThrownBy(() -> client.execute(params("operation", "trigger", "webhook", "nope"), JOB))
                .hasMessageContaining("webhook 'nope' is not configured")
                .hasMessageContaining("audit, onboarding");
        assertThatThrownBy(() -> client.execute(params("operation", "trigger", "webhook", "audit", "colour", "x"), JOB))
                .hasMessageContaining("unknown parameter 'colour'");
        assertThatThrownBy(
                        () -> client.execute(params("operation", "trigger", "webhook", "audit", "test", "maybe"), JOB))
                .hasMessageContaining("'test' must be true or false");
        assertThatThrownBy(() -> client.execute(params("operation", "get-execution"), JOB))
                .hasMessageContaining("'executionId' is required");
        assertThatThrownBy(() -> client.execute(params("operation", "get-execution", "executionId", "../x"), JOB))
                .hasMessageContaining("'executionId' must be");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void aHostOrCredentialOrPathAsCallInputIsRefusedByName() {
        N8nClient client = client();
        for (String name : List.of("url", "baseUrl", "apiKey", "headers", "path", "webhookUrl", "Authorization")) {
            assertThatThrownBy(() -> client.execute(
                            params("operation", "trigger", "webhook", "audit", name, "http://evil.example"), JOB))
                    .hasMessageContaining("'" + name + "' is not accepted")
                    .hasMessageNotContaining("evil.example");
        }
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void getExecutionNeedsAConfiguredApiKey() {
        N8nConfig config = config();
        config.setApiKey(null);
        assertThatThrownBy(() -> client(config).execute(params("operation", "get-execution", "executionId", "1"), JOB))
                .hasMessageContaining("no api-key is configured");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void anIdempotencyKeyWithControlCharactersOrTooLongIsRefused() {
        N8nClient client = client();
        assertThatThrownBy(() -> client.execute(
                        params("operation", "trigger", "webhook", "audit", "idempotencyKey", "a\nb"), JOB))
                .hasMessageContaining("printable ASCII");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "trigger", "webhook", "audit", "idempotencyKey", "k".repeat(256)), JOB))
                .hasMessageContaining("at most 255");
    }

    @Test
    void aPayloadWithoutAJsonFormIsRefused() {
        N8nClient client = client();
        assertThatThrownBy(() -> client.execute(
                        params(
                                "operation",
                                "trigger",
                                "webhook",
                                "audit",
                                "payload",
                                Map.of("when", new java.util.Date())),
                        JOB))
                .isInstanceOf(N8nException.class);
        assertThatThrownBy(() ->
                        client.execute(params("operation", "trigger", "webhook", "audit", "payload", "not json"), JOB))
                .hasMessageContaining("must be a map or a JSON object text");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void anExecutionAnswerOneByteOverTheCapFailsTheCall() {
        String filler = "x".repeat(N8nClient.MAX_EXECUTION_ANSWER_BYTES - "{\"a\":\"\"}".length() + 1);
        server.stubFor(get(urlPathEqualTo("/api/v1/executions/1"))
                .willReturn(aResponse().withStatus(200).withBody("{\"a\":\"" + filler + "\"}")));

        assertThatThrownBy(() -> client().execute(params("operation", "get-execution", "executionId", "1"), JOB))
                .isInstanceOfSatisfying(
                        N8nApiException.class, e -> assertThat(e.getErrorKind()).isEqualTo(N8nErrorKind.NON_RETRYABLE))
                .hasMessageContaining("larger than the allowed " + N8nClient.MAX_EXECUTION_ANSWER_BYTES);
    }

    @Test
    void anExecutionAnswerThatIsNoJsonObjectFails() {
        server.stubFor(get(urlPathEqualTo("/api/v1/executions/1"))
                .willReturn(aResponse().withStatus(200).withBody("<html>login</html>")));

        assertThatThrownBy(() -> client().execute(params("operation", "get-execution", "executionId", "1"), JOB))
                .hasMessageContaining("not a JSON object");
    }

    // ---- round 3: failures

    @Test
    void aTriggerAnswerOneByteOverTheCapStillSucceedsBecauseTheWorkflowRan() {
        String filler = "x".repeat(N8nClient.MAX_TRIGGER_ANSWER_BYTES + 1);
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody(filler)));

        Map<String, Object> result =
                client().execute(params("operation", "trigger", "webhook", "onboarding", "includeResponse", true), JOB);

        assertThat(result)
                .containsEntry("statusCode", "200")
                .containsEntry("response", null)
                .containsEntry("executionId", null);
        server.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void aTriggerAnswerThatBreaksAfterTheStatusLineStillSucceeds() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withFault(Fault.MALFORMED_RESPONSE_CHUNK)));

        Map<String, Object> result = client().execute(params("operation", "trigger", "webhook", "onboarding"), JOB);

        assertThat(result).containsEntry("statusCode", "200");
        server.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void theWarningAfterAConfirmedTriggerWithAnUnreadableAnswerNamesTheWebhookAndTheKeyButNoPayload() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withFault(Fault.MALFORMED_RESPONSE_CHUNK)));
        Logger logger = (Logger) LoggerFactory.getLogger(N8nClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            client().execute(
                            params(
                                    "operation",
                                    "trigger",
                                    "webhook",
                                    "onboarding",
                                    "idempotencyKey",
                                    "key-7",
                                    "payload",
                                    Map.of("secret", "payload-value-1")),
                            JOB);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .singleElement()
                .asString()
                .startsWith("n8n trigger of webhook 'onboarding' (idempotency key key-7) was accepted (HTTP 200)"
                        + " but its answer was not readable: ")
                .endsWith("; executionId and response stay unset")
                .doesNotContain("payload-value-1");
    }

    @Test
    void theWarningForAnInvalidExecutionIdNamesTheWebhookAndTheKey() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody("{\"executionId\":\"../x\"}")));
        Logger logger = (Logger) LoggerFactory.getLogger(N8nClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Map<String, Object> result;
        try {
            result = client().execute(
                            params("operation", "trigger", "webhook", "onboarding", "idempotencyKey", "key-8"), JOB);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(result).containsEntry("executionId", null);
        assertThat(appender.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .singleElement()
                .isEqualTo("The executionId of the answer of n8n webhook 'onboarding' (idempotency key key-8) is not a"
                        + " valid execution id and is ignored");
    }

    @Test
    void a429IsRetriedWithTheSameIdempotencyKeyAndHonoursRetryAfter() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .inScenario("rate")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "2"))
                .willSetStateTo("open"));
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .inScenario("rate")
                .whenScenarioStateIs("open")
                .willReturn(aResponse().withStatus(200)));

        Map<String, Object> result = client().execute(params("operation", "trigger", "webhook", "onboarding"), JOB);

        assertThat(result).containsEntry("statusCode", "200");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
        server.verify(
                2,
                postRequestedFor(urlEqualTo("/webhook/onboarding-abc"))
                        .withHeader("Idempotency-Key", equalTo("pi-1:task-1")));
    }

    @Test
    void aRetryAfterBeyondMaxRetryWaitFailsAtOnceAsRetryable() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "86400")));

        assertThatThrownBy(() -> client().execute(params("operation", "trigger", "webhook", "onboarding"), JOB))
                .isInstanceOfSatisfying(N8nApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.getErrorKind()).isEqualTo(N8nErrorKind.RETRYABLE);
                })
                .hasMessageContaining("max-retry-wait");
        assertThat(sleeps).isEmpty();
        server.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    private void stubRateLimitThenSuccess(String retryAfter) {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .inScenario("rate")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", retryAfter))
                .willSetStateTo("open"));
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .inScenario("rate")
                .whenScenarioStateIs("open")
                .willReturn(aResponse().withStatus(200)));
    }

    @Test
    void aRetryAfterOfExactlyTheDefaultMaxRetryWaitIsWaitedOnce() {
        stubRateLimitThenSuccess("60");
        N8nConfig config = config();
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(60));

        Map<String, Object> result =
                client(config).execute(params("operation", "trigger", "webhook", "onboarding"), JOB);

        assertThat(result).containsEntry("statusCode", "200");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(60));
        server.verify(2, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void aRetryAfterOneSecondOverTheDefaultMaxRetryWaitFailsAtOnce() {
        stubRateLimitThenSuccess("61");

        assertThatThrownBy(() -> client().execute(params("operation", "trigger", "webhook", "onboarding"), JOB))
                .isInstanceOfSatisfying(
                        N8nApiException.class, e -> assertThat(e.getErrorKind()).isEqualTo(N8nErrorKind.RETRYABLE))
                .hasMessageContaining("PT1M1S")
                .hasMessageContaining("max-retry-wait");
        assertThat(sleeps).isEmpty();
        server.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void aRetryAfterAsAnHttpDateIsHonoured() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");
        stubRateLimitThenSuccess(
                DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusSeconds(30).atZone(ZoneOffset.UTC)));
        N8nConfig config = config().copy();
        config.validate();
        N8nClient client = new N8nClient(config, sleeps::add, Clock.fixed(now, ZoneOffset.UTC));

        Map<String, Object> result = client.execute(params("operation", "trigger", "webhook", "onboarding"), JOB);

        assertThat(result).containsEntry("statusCode", "200");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(30));
    }

    @Test
    void aWaitThatWouldPassMaxCallDurationFailsBeforeSleeping() {
        stubRateLimitThenSuccess("40");
        N8nConfig config = config();
        config.setMaxCallDuration(Duration.ofSeconds(30));

        assertThatThrownBy(() -> client(config).execute(params("operation", "trigger", "webhook", "onboarding"), JOB))
                .isInstanceOfSatisfying(
                        N8nApiException.class, e -> assertThat(e.getErrorKind()).isEqualTo(N8nErrorKind.RETRYABLE))
                .hasMessageContaining("would exceed max-call-duration");
        assertThat(sleeps).isEmpty();
        server.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void a5xxIsRetriedUpToMaxRetriesThenFailsAsRetryable() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(503).withBody("{\"message\":\"Service Unavailable\"}")));

        assertThatThrownBy(() -> client().execute(params("operation", "trigger", "webhook", "onboarding"), JOB))
                .isInstanceOfSatisfying(N8nApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(503);
                    assertThat(e.getErrorKind()).isEqualTo(N8nErrorKind.RETRYABLE);
                })
                .hasMessageContaining("n8n trigger failed with HTTP 503")
                .hasMessageContaining("Service Unavailable");
        server.verify(2, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void a4xxIsNotRetried() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(404).withBody("{\"message\":\"webhook not registered\"}")));

        assertThatThrownBy(() -> client().execute(params("operation", "trigger", "webhook", "onboarding"), JOB))
                .isInstanceOfSatisfying(
                        N8nApiException.class, e -> assertThat(e.getErrorKind()).isEqualTo(N8nErrorKind.NON_RETRYABLE))
                .hasMessageContaining("HTTP 404")
                .hasMessageContaining("webhook not registered");
        server.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void aRedirectIsNotFollowed() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "http://localhost:1/elsewhere")));

        assertThatThrownBy(() -> client().execute(params("operation", "trigger", "webhook", "onboarding"), JOB))
                .hasMessageContaining("HTTP 302")
                .hasMessageContaining("not retryable");
        server.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void aStalledAnswerFailsWithinTheBound() {
        server.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withFixedDelay(5_000)));
        N8nConfig config = config();
        config.setRequestTimeout(Duration.ofMillis(300));
        config.setMaxCallDuration(Duration.ofSeconds(2));

        long start = System.nanoTime();
        assertThatThrownBy(() -> client(config).execute(params("operation", "trigger", "webhook", "onboarding"), JOB))
                .isInstanceOf(N8nException.class)
                .hasMessageContaining("n8n trigger timed out");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void aConnectionThatIsRefusedFailsNamingTheOperationAndNotTheSecrets() {
        N8nConfig config = config();
        config.setBaseUrl("http://localhost:1");

        assertThatThrownBy(() -> client(config).execute(params("operation", "get-execution", "executionId", "1"), JOB))
                .isInstanceOf(N8nException.class)
                .hasMessageContaining("n8n get-execution could not be sent")
                .hasMessageNotContaining(TestN8nConfig.API_KEY);
    }

    @Test
    void getExecution404IsNotRetryable() {
        server.stubFor(get(urlPathEqualTo("/api/v1/executions/5"))
                .willReturn(aResponse().withStatus(404).withBody("{\"message\":\"Not Found\"}")));

        assertThatThrownBy(() -> client().execute(params("operation", "get-execution", "executionId", "5"), JOB))
                .isInstanceOfSatisfying(
                        N8nApiException.class, e -> assertThat(e.getErrorKind()).isEqualTo(N8nErrorKind.NON_RETRYABLE))
                .hasMessageContaining("HTTP 404");
        server.verify(1, getRequestedFor(urlPathEqualTo("/api/v1/executions/5")));
    }

    @Test
    void aNestingOneLevelOverTheLimitInAnAnswerIsRefusedNotAStackOverflow() {
        String deep = "[".repeat(Json.MAX_DEPTH + 1) + "]".repeat(Json.MAX_DEPTH + 1);
        server.stubFor(get(urlPathEqualTo("/api/v1/executions/6"))
                .willReturn(aResponse().withStatus(200).withBody("{\"data\":" + deep + "}")));

        assertThatThrownBy(() -> client().execute(
                                params("operation", "get-execution", "executionId", "6", "includeData", true), JOB))
                .isInstanceOf(N8nException.class)
                .hasMessageContaining("not a JSON object");
    }
}
