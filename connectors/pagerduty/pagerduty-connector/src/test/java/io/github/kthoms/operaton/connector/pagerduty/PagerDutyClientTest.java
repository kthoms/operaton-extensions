/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** The client against WireMock, the protocol-level stub of the hosted PagerDuty API. */
class PagerDutyClientTest {

    /** Generous on purpose (a slow CI runner): a stalled exchange without the deadline never ends. */
    private static final Duration STALL_BOUND = Duration.ofSeconds(15);

    private static WireMockServer wireMock;
    private final RecordingSleeper sleeper = new RecordingSleeper();

    @BeforeAll
    static void start() {
        wireMock = new WireMockServer(wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stop() {
        wireMock.stop();
    }

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private ch.qos.logback.classic.Logger clientLogger;
    private Level previousLevel;

    @BeforeEach
    void reset() {
        wireMock.resetAll();
        clientLogger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(PagerDutyClient.class);
        previousLevel = clientLogger.getLevel();
        clientLogger.setLevel(Level.ALL);
        appender.start();
        clientLogger.addAppender(appender);
    }

    @AfterEach
    void release() {
        clientLogger.detachAppender(appender);
        appender.stop();
        clientLogger.setLevel(previousLevel);
    }

    private List<String> logged(Level level) {
        return appender.list.stream()
                .filter(event -> event.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private PagerDutyRegistry registry() {
        return registry(2);
    }

    private PagerDutyRegistry registry(int maxRetries) {
        return new PagerDutyRegistry(config(maxRetries, "http://localhost:" + wireMock.port()), sleeper);
    }

    private static PagerDutyConfig config(int maxRetries, String baseUrl) {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        config.setBaseUrl(baseUrl);
        config.setMaxRetries(maxRetries);
        config.setRetryDelay(Duration.ofMillis(10));
        return config;
    }

    private static final Map<String, Object> RESOLVE = Map.of("operation", "resolve", "dedupKey", "k");

    private static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            params.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return params;
    }

    private static void stubSuccess() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"k-1\"}")));
    }

    @Test
    void triggerSendsTheEventAndReturnsTheDedupKey() {
        stubSuccess();
        Map<String, Object> result = registry()
                .execute(
                        params(
                                "operation",
                                "trigger",
                                "summary",
                                "Deployment failed",
                                "source",
                                "deploy-1",
                                "severity",
                                "critical",
                                "dedupKey",
                                "incident-7",
                                "customDetails",
                                "{\"environment\":\"prod\"}"),
                        null);

        assertThat(result).containsEntry("status", "success").containsEntry("dedupKey", "k-1");
        wireMock.verify(postRequestedFor(urlEqualTo("/v2/enqueue")).withRequestBody(equalToJson("""
                        {"routing_key":"abc123def456ghi789jkl012mno345pq","event_action":"trigger",
                         "dedup_key":"incident-7",
                         "payload":{"summary":"Deployment failed","source":"deploy-1","severity":"critical",
                                    "custom_details":{"environment":"prod"}}}
                        """)));
    }

    @Test
    void triggerDefaultsTheDedupKeyToTheProcessInstanceId() {
        stubSuccess();
        registry()
                .execute(
                        params("operation", "trigger", "summary", "s", "source", "src", "severity", "error"),
                        "process-42");

        wireMock.verify(postRequestedFor(urlEqualTo("/v2/enqueue")).withRequestBody(equalToJson("""
                        {"routing_key":"abc123def456ghi789jkl012mno345pq","event_action":"trigger",
                         "dedup_key":"process-42",
                         "payload":{"summary":"s","source":"src","severity":"error"}}
                        """)));
    }

    @Test
    void triggerWithoutAnyDedupKeyFails() {
        assertThatThrownBy(() -> registry()
                        .execute(
                                params("operation", "trigger", "summary", "s", "source", "src", "severity", "error"),
                                null))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("dedupKey");
    }

    @Test
    void acknowledgeSendsOnlyTheDedupKey() {
        stubSuccess();
        registry().execute(params("operation", "acknowledge", "dedupKey", "incident-7"), null);

        wireMock.verify(postRequestedFor(urlEqualTo("/v2/enqueue")).withRequestBody(equalToJson("""
                        {"routing_key":"abc123def456ghi789jkl012mno345pq","event_action":"acknowledge",
                         "dedup_key":"incident-7"}
                        """)));
    }

    @Test
    void resolveSendsOnlyTheDedupKey() {
        stubSuccess();
        registry().execute(params("operation", "resolve", "dedupKey", "incident-7"), null);

        wireMock.verify(postRequestedFor(urlEqualTo("/v2/enqueue")).withRequestBody(equalToJson("""
                        {"routing_key":"abc123def456ghi789jkl012mno345pq","event_action":"resolve",
                         "dedup_key":"incident-7"}
                        """)));
    }

    @Test
    void changeSendsAChangeEvent() {
        wireMock.stubFor(post(urlEqualTo("/v2/change/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Change event processed\"}")));

        Map<String, Object> result = registry()
                .execute(
                        params(
                                "operation",
                                "change",
                                "summary",
                                "Build 42 deployed",
                                "source",
                                "pipeline",
                                "customDetails",
                                Map.of("version", "42")),
                        null);

        assertThat(result).containsEntry("message", "Change event processed");
        wireMock.verify(postRequestedFor(urlEqualTo("/v2/change/enqueue")).withRequestBody(equalToJson("""
                        {"routing_key":"abc123def456ghi789jkl012mno345pq",
                         "payload":{"summary":"Build 42 deployed","source":"pipeline",
                                    "custom_details":{"version":"42"}}}
                        """)));
    }

    @Test
    void badRequestIsNonRetryable() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"invalid event\",\"message\":\"Event object is invalid\"}")));

        assertThatThrownBy(() -> registry().execute(params("operation", "resolve", "dedupKey", "k"), null))
                .isInstanceOfSatisfying(PagerDutyApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getErrorKind()).isEqualTo(PagerDutyErrorKind.NON_RETRYABLE);
                    assertThat(e.getMessage()).contains("HTTP 400").contains("Event object is invalid");
                });
        wireMock.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void rateLimitIsRetriedAndThenSucceeds() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .inScenario("rate-limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0"))
                .willSetStateTo("accepted"));
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .inScenario("rate-limit")
                .whenScenarioStateIs("accepted")
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"k\"}")));

        Map<String, Object> result = registry().execute(params("operation", "resolve", "dedupKey", "k"), null);

        assertThat(result).containsEntry("status", "success");
        wireMock.verify(2, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void rateLimitAfterTheRetriesIsRetryable() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0")));

        assertThatThrownBy(() -> registry(1).execute(params("operation", "resolve", "dedupKey", "k"), null))
                .isInstanceOfSatisfying(PagerDutyApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.getErrorKind()).isEqualTo(PagerDutyErrorKind.RETRYABLE);
                });
        wireMock.verify(2, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void serverErrorAfterTheRetriesIsRetryable() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue")).willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> registry(1).execute(params("operation", "resolve", "dedupKey", "k"), null))
                .isInstanceOfSatisfying(
                        PagerDutyApiException.class,
                        e -> assertThat(e.getErrorKind()).isEqualTo(PagerDutyErrorKind.RETRYABLE));
    }

    @Test
    void unknownOperationFails() {
        assertThatThrownBy(() -> registry().execute(params("operation", "page"), null))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("unknown operation");
    }

    @Test
    void credentialsAreRejectedAsCallInput() {
        assertThatThrownBy(() -> registry()
                        .execute(
                                params(
                                        "operation",
                                        "trigger",
                                        "summary",
                                        "s",
                                        "source",
                                        "src",
                                        "severity",
                                        "error",
                                        "routingKey",
                                        "leak"),
                                null))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("configuration");
    }

    @Test
    void unknownParameterFails() {
        assertThatThrownBy(() -> registry()
                        .execute(params("operation", "resolve", "dedupKey", "k", "severity", "critical"), null))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("unknown parameter");
    }

    @Test
    void invalidSeverityFails() {
        assertThatThrownBy(() -> registry()
                        .execute(
                                params("operation", "trigger", "summary", "s", "source", "src", "severity", "urgent"),
                                null))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("severity");
    }

    // --- the status table -----------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 408, 413})
    void clientErrorsAreNonRetryableAndSendOneRequest(int status) {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse().withStatus(status).withBody("{\"message\":\"nope\"}")));

        assertThatThrownBy(() -> registry().execute(RESOLVE, null))
                .isInstanceOfSatisfying(PagerDutyApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getErrorKind()).isEqualTo(PagerDutyErrorKind.NON_RETRYABLE);
                    assertThat(e.getMessage()).contains("HTTP " + status).contains("nope");
                });
        assertThat(wireMock.getAllServeEvents()).hasSize(1);
        assertThat(sleeper.waits).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 504})
    void serverErrorsAreRetriedAndThenRetryable(int status) {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue")).willReturn(aResponse().withStatus(status)));

        assertThatThrownBy(() -> registry(2).execute(RESOLVE, null))
                .isInstanceOfSatisfying(PagerDutyApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getErrorKind()).isEqualTo(PagerDutyErrorKind.RETRYABLE);
                });
        assertThat(wireMock.getAllServeEvents()).hasSize(3);
        assertThat(sleeper.waits).containsExactly(Duration.ofMillis(10), Duration.ofMillis(20));
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302})
    void aRedirectIsNotFollowedAndNonRetryable(int status) {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(status)
                        .withHeader("Location", "http://localhost:" + wireMock.port() + "/elsewhere")));
        wireMock.stubFor(post(urlEqualTo("/elsewhere")).willReturn(aResponse().withStatus(202)));

        assertThatThrownBy(() -> registry().execute(RESOLVE, null))
                .isInstanceOfSatisfying(PagerDutyApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getErrorKind()).isEqualTo(PagerDutyErrorKind.NON_RETRYABLE);
                });
        assertThat(wireMock.getAllServeEvents()).hasSize(1);
        wireMock.verify(0, postRequestedFor(urlEqualTo("/elsewhere")));
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 201, 204})
    void onlyHttp202IsSuccess(int status) {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(status)
                        .withBody(status == 204 ? "" : "{\"status\":\"success\",\"dedup_key\":\"k\"}")));

        assertThatThrownBy(() -> registry().execute(RESOLVE, null))
                .isInstanceOfSatisfying(PagerDutyApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getErrorKind()).isEqualTo(PagerDutyErrorKind.NON_RETRYABLE);
                    assertThat(e.getMessage()).contains("202");
                });
        assertThat(wireMock.getAllServeEvents()).hasSize(1);
    }

    // --- an accepted event is never a failure -------------------------------------------------------

    private void stub202(String body) {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse().withStatus(202).withBody(body)));
    }

    static Stream<String> unreadableAcceptedAnswers() {
        return Stream.of("", "   ", "accepted", "[1,2]", "{\"status\":", "x".repeat(70_000));
    }

    @ParameterizedTest
    @MethodSource("unreadableAcceptedAnswers")
    void anAcceptedEventWithAnUnreadableAnswerSucceedsWithTheSentDedupKeyAndAWarning(String body) {
        stub202(body);

        Map<String, Object> result = registry().execute(Map.of("operation", "resolve", "dedupKey", "sent-1"), null);

        assertThat(result).containsOnly(Map.entry("status", "success"), Map.entry("dedupKey", "sent-1"));
        assertThat(logged(Level.WARN))
                .anyMatch(line -> line.startsWith(
                        "PagerDuty resolve accepted the event (HTTP 202) but its answer" + " was not readable: "));
        assertThat(wireMock.getAllServeEvents()).hasSize(1);
    }

    @Test
    void anAcceptedChangeEventWithAnUnreadableAnswerHasNoDedupKey() {
        wireMock.stubFor(
                post(urlEqualTo("/v2/change/enqueue")).willReturn(aResponse().withStatus(202)));

        Map<String, Object> result =
                registry().execute(params("operation", "change", "summary", "s", "source", "src"), null);

        assertThat(result).containsOnly(Map.entry("status", "success"));
        assertThat(logged(Level.WARN)).anyMatch(line -> line.contains("PagerDuty change accepted the event"));
    }

    @Test
    void aNumericDedupKeyInTheAnswerIsConvertedToText() {
        stub202("{\"status\":\"success\",\"message\":7,\"dedup_key\":123456789012345678901234567890}");

        Map<String, Object> result = registry().execute(RESOLVE, null);

        assertThat(result)
                .containsEntry("status", "success")
                .containsEntry("message", "7")
                .containsEntry("dedupKey", "123456789012345678901234567890");
    }

    @Test
    void anObjectOrArrayValueInTheAnswerIsConvertedToJsonText() {
        stub202("{\"status\":\"success\",\"message\":{\"a\":1},\"dedup_key\":[\"x\",true]}");

        Map<String, Object> result = registry().execute(RESOLVE, null);

        assertThat(result).containsEntry("message", "{\"a\":1}").containsEntry("dedupKey", "[\"x\",true]");
    }

    @Test
    void aSlowBodyAfterThe202StatusLineIsStillSuccessAndEndsByTheDeadline() throws Exception {
        try (StallingServer server = new StallingServer("HTTP/1.1 202 Accepted", "{\"status\"")) {
            PagerDutyConfig config = config(0, "http://localhost:" + server.port());
            config.setRequestTimeout(Duration.ofMillis(300));
            long start = System.nanoTime();

            Map<String, Object> result = new PagerDutyRegistry(config, sleeper).execute(RESOLVE, null);

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as("the 300 ms timeout ends the call; the bound only separates \"ended\" from \"hung\"")
                    .isLessThan(STALL_BOUND);
            assertThat(result).containsOnly(Map.entry("status", "success"), Map.entry("dedupKey", "k"));
            assertThat(logged(Level.WARN)).anyMatch(line -> line.contains("answer was not readable: no complete"));
        }
    }

    @Test
    void aSlowBodyAfterAnErrorStatusLineFailsNamingTheOperationAndTheBound() throws Exception {
        try (StallingServer server = new StallingServer("HTTP/1.1 429 Too Many Requests", "{\"mess")) {
            PagerDutyConfig config = config(0, "http://localhost:" + server.port());
            config.setRequestTimeout(Duration.ofMillis(300));
            long start = System.nanoTime();

            assertThatThrownBy(() -> new PagerDutyRegistry(config, sleeper).execute(RESOLVE, null))
                    .isInstanceOf(PagerDutyException.class)
                    .hasMessageContaining("PagerDuty resolve")
                    .hasMessageContaining("request-timeout")
                    .hasMessageContaining("max-call-duration");

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as("the 300 ms timeout ends the call; the bound only separates \"ended\" from \"hung\"")
                    .isLessThan(STALL_BOUND);
        }
    }

    @Test
    void anAnswerSlowerThanTheRequestTimeoutFailsByTheDeadlineAndIsNotRetried() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse().withStatus(202).withFixedDelay(3_000)));
        PagerDutyConfig config = config(3, "http://localhost:" + wireMock.port());
        config.setRequestTimeout(Duration.ofMillis(300));
        long start = System.nanoTime();

        assertThatThrownBy(() -> new PagerDutyRegistry(config, sleeper).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyException.class)
                .isNotInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("PagerDuty resolve")
                .hasMessageContaining("request-timeout");

        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .as("the 300 ms timeout ends the call; the bound only separates \"ended\" from \"hung\"")
                .isLessThan(STALL_BOUND);
        assertThat(wireMock.getAllServeEvents()).hasSize(1);
        assertThat(sleeper.waits).isEmpty();
    }

    // --- transport failures ---------------------------------------------------------------------------

    @Test
    void aRefusedConnectionFailsNamingTheOperationAndIsNotRetried() {
        PagerDutyRegistry registry = new PagerDutyRegistry(config(3, "http://localhost:1"), sleeper);

        assertThatThrownBy(() -> registry.execute(RESOLVE, null))
                .isInstanceOf(PagerDutyException.class)
                .isNotInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("PagerDuty resolve could not be sent");
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aConnectionResetFailsNamingTheOperationAndIsNotRetried() {
        wireMock.stubFor(
                post(urlEqualTo("/v2/enqueue")).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        assertThatThrownBy(() -> registry(3).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyException.class)
                .isNotInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("PagerDuty resolve");
        assertThat(wireMock.getAllServeEvents()).hasSize(1);
        assertThat(sleeper.waits).isEmpty();
    }

    // --- the error answer ---------------------------------------------------------------------------------

    private PagerDutyApiException badRequestWith(String body) {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse().withStatus(400).withBody(body)));
        try {
            registry().execute(RESOLVE, null);
        } catch (PagerDutyApiException e) {
            return e;
        }
        throw new AssertionError("the 400 answer did not fail the call");
    }

    @Test
    void theErrorsOfTheAnswerFollowTheMessage() {
        String body = Json.write(
                Map.of("message", "Event object is invalid", "errors", List.of("routing_key is bad", "x is missing")));

        assertThat(badRequestWith(body).getMessage())
                .contains("Event object is invalid; routing_key is bad; x is missing");
    }

    @Test
    void controlCharactersOfTheAnswerAreReplacedByASpace() {
        String body = Json.write(Map.of("message", "line1\nline2\r\u0000\u007fend\u001b[31m"));

        String message = badRequestWith(body).getMessage();

        assertThat(message).contains("line1 line2   end [31m");
        assertThat(message).doesNotContain("\n").doesNotContain("\r").doesNotContain("\u0000");
        assertThat(message).doesNotContain("\u007f").doesNotContain("\u001b");
    }

    @Test
    void aLongAnswerMessageIsCutAt200CharactersWithAnEllipsis() {
        String message =
                badRequestWith(Json.write(Map.of("message", "x".repeat(300)))).getMessage();

        assertThat(message).contains("x".repeat(200) + "...").doesNotContain("x".repeat(201));
    }

    @Test
    void aControlCharacterIsReplacedBeforeTheCut() {
        // 199 characters, a newline, then more: the replaced newline is kept inside the 200 characters
        String message = badRequestWith(Json.write(Map.of("message", "y".repeat(199) + "\nzz")))
                .getMessage();

        assertThat(message).contains("y".repeat(199) + " ...").doesNotContain("zz");
    }

    @Test
    void anUnreadableErrorAnswerIsReportedAsSuchAndLoggedAtDebug() {
        assertThat(badRequestWith("<html>oops</html>").getMessage()).contains("no readable message");
        assertThat(logged(Level.DEBUG)).anyMatch(line -> line.contains("PagerDutyException"));
    }

    @Test
    void anAnswerWithoutMessageOrErrorsSaysSo() {
        assertThat(badRequestWith("{\"status\":\"invalid\"}").getMessage()).contains("no message");
    }

    @Test
    void anErrorAnswerOverTheLimitFailsNamingTheOperationAndTheLimitWithoutRetry() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse().withStatus(503).withBody("{\"message\":\"" + "x".repeat(70_000) + "\"}")));

        assertThatThrownBy(() -> registry(3).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("PagerDuty resolve")
                .hasMessageContaining("HTTP 503")
                .hasMessageContaining(String.valueOf(PagerDutyClient.MAX_ANSWER_BYTES));
        assertThat(wireMock.getAllServeEvents()).hasSize(1);
        assertThat(sleeper.waits).isEmpty();
    }

    // --- validation fails before any request ----------------------------------------------------------------

    static Stream<Map<String, Object>> invalidCalls() {
        return Stream.of(
                params("operation", "page"),
                params("operation", "trigger", "summary", "s", "source", "src", "severity", "urgent"),
                params("operation", "trigger", "summary", "s", "source", "src", "severity", "error"),
                params("operation", "trigger", "summary", "s", "source", "src"),
                params("operation", "resolve"),
                params("operation", "resolve", "dedupKey", "k", "routingKey", "leak"),
                params("operation", "change", "summary", "s"),
                params("operation", "change", "summary", "s", "source", "src", "customDetails", "[1]"),
                params("operation", "change", "summary", "s", "source", "src", "dedupKey", "k"),
                params("summary", "s"));
    }

    @ParameterizedTest
    @MethodSource("invalidCalls")
    void aCallThatFailsValidationNeverReachesTheService(Map<String, Object> parameters) {
        stubSuccess();

        assertThatThrownBy(() -> registry().execute(parameters, null)).isInstanceOf(PagerDutyException.class);

        assertThat(wireMock.getAllServeEvents()).isEmpty();
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void theRateLimitRetryWaitsTheRetryAfterThatWasAsked() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "2")));

        assertThatThrownBy(() -> registry(2).execute(RESOLVE, null)).isInstanceOf(PagerDutyApiException.class);

        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(2));
    }

    /**
     * A server that sends a status line, headers announcing a body and part of it, then stalls until the
     * test closes it: the wait for the headers is over, only the body read can still hang.
     */
    static final class StallingServer implements AutoCloseable {
        private final ServerSocket server;
        private final Thread thread;
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicReference<Throwable> ended = new AtomicReference<>();

        StallingServer(String statusLine, String partialBody) throws IOException {
            server = new ServerSocket(0);
            thread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    drainRequest(socket.getInputStream());
                    OutputStream out = socket.getOutputStream();
                    out.write((statusLine + "\r\nContent-Type: application/json\r\nContent-Length: 1000\r\n\r\n"
                                    + partialBody)
                            .getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    release.await(10, TimeUnit.SECONDS);
                } catch (IOException | InterruptedException e) {
                    ended.set(e);
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        int port() {
            return server.getLocalPort();
        }

        /** Reads the request headers and its body, so the client has sent everything. */
        private static void drainRequest(InputStream in) throws IOException {
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            while (!head.toString(StandardCharsets.ISO_8859_1).endsWith("\r\n\r\n")) {
                int b = in.read();
                if (b < 0) {
                    throw new IOException("the client closed before the request was complete");
                }
                head.write(b);
            }
            String text = head.toString(StandardCharsets.ISO_8859_1).toLowerCase(java.util.Locale.ROOT);
            int at = text.indexOf("content-length:");
            if (at >= 0) {
                int length = Integer.parseInt(text.substring(at + "content-length:".length(), text.indexOf("\r\n", at))
                        .trim());
                in.readNBytes(length);
            }
        }

        @Override
        public void close() throws IOException {
            release.countDown();
            server.close();
        }
    }

    /** Records the waits instead of sleeping. */
    static final class RecordingSleeper implements Sleeper {
        final List<Duration> waits = new ArrayList<>();

        @Override
        public void sleep(Duration duration) {
            waits.add(duration);
        }
    }
}
