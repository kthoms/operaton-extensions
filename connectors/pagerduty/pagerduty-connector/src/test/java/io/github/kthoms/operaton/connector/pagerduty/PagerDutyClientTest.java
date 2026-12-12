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

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The client against WireMock, the protocol-level stub of the hosted PagerDuty API. */
class PagerDutyClientTest {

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

    @BeforeEach
    void reset() {
        wireMock.resetAll();
    }

    private PagerDutyRegistry registry() {
        return registry(2);
    }

    private PagerDutyRegistry registry(int maxRetries) {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        config.setBaseUrl("http://localhost:" + wireMock.port());
        config.setMaxRetries(maxRetries);
        config.setRetryDelay(Duration.ofMillis(10));
        return new PagerDutyRegistry(config, sleeper);
    }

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

    /** Records the waits instead of sleeping. */
    static final class RecordingSleeper implements Sleeper {
        final List<Duration> waits = new ArrayList<>();

        @Override
        public void sleep(Duration duration) {
            waits.add(duration);
        }
    }
}
