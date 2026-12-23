/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.AGR;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.INST;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.connector.openbanking.Stubs.RecordingSleeper;
import io.github.kthoms.operaton.connector.openbanking.internal.CallContext;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/** Round 3: throttling, server errors, timeouts, oversized answers and the retry of a job that lost its answer. */
class ProviderFailureTest {

    private static final String REQUISITION_PATH = "/api/v2/requisitions/" + REQ + "/";
    private static final CallContext JOB = new CallContext("pi-1", "job-1", "askConsent");

    private RecordingSleeper sleeper;
    private OpenBankingConfig config;
    private OpenBankingRegistry registry;

    @BeforeEach
    void setUp() {
        WIREMOCK.resetAll();
        Stubs.gcToken();
        config = Stubs.gocardless();
        sleeper = new RecordingSleeper();
        registry = Stubs.registry("bank", config, sleeper);
    }

    private void status() {
        run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ);
    }

    @Test
    void aThrottledReadWaitsForRetryAfterWithinTheCapAndThenSucceeds() {
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .inScenario("throttle")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "1")
                        .withBody("{}"))
                .willSetStateTo("open"));
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .inScenario("throttle")
                .whenScenarioStateIs("open")
                .willReturn(json(200, Stubs.requisition(REQ, "LN", "r", List.of(ACC)))));

        assertThat(run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                .containsEntry("status", "LINKED");

        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void aRetryAfterBeyondTheCapFailsAtOnceAndNamesTheWait() {
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "60")
                        .withBody("{}")));

        assertThatThrownBy(this::status)
                .isInstanceOfSatisfying(OpenBankingApiException.class, e -> {
                    assertThat(e.httpStatus()).isEqualTo(429);
                    assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(60));
                })
                .hasMessageContaining("HTTP 429")
                .hasMessageContaining("retry after PT1M");
        assertThat(sleeper.waits).isEmpty();
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
    }

    @Test
    void aRetryAfterEqualToMaxRetryWaitIsWaitedFor() {
        String limit = String.valueOf(config.getMaxRetryWait().toSeconds());
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .inScenario("boundary")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", limit))
                .willSetStateTo("open"));
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .inScenario("boundary")
                .whenScenarioStateIs("open")
                .willReturn(json(200, Stubs.requisition(REQ, "LN", "r", List.of(ACC)))));

        assertThat(run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                .containsEntry("status", "LINKED");

        assertThat(sleeper.waits).containsExactly(config.getMaxRetryWait());
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
    }

    @Test
    void aRetryAfterOneSecondAboveMaxRetryWaitFailsAtOnceWithoutSleepingAndIsNoBpmnError() {
        String above = String.valueOf(config.getMaxRetryWait().toSeconds() + 1);
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", above)));

        assertThatThrownBy(this::status)
                .isInstanceOfSatisfying(OpenBankingApiException.class, e -> {
                    assertThat(e.httpStatus()).isEqualTo(429);
                    assertThat(e.retryAfter())
                            .isEqualTo(config.getMaxRetryWait().plusSeconds(1));
                })
                .isNotInstanceOf(BpmnError.class);
        assertThat(sleeper.waits).isEmpty();
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
    }

    @Test
    void aNegativeOrGarbageRetryAfterIsIgnoredAndTheBackoffUsed() {
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "-5")
                        .withBody("{}")));

        assertThatThrownBy(this::status).isInstanceOf(OpenBankingApiException.class);

        // retry-delay 10 ms, doubling, max-retries 2
        assertThat(sleeper.waits).containsExactly(Duration.ofMillis(10), Duration.ofMillis(20));
        WIREMOCK.verify(3, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
    }

    @Test
    void aServerErrorOnAReadIsRetriedUpToMaxRetriesThenFails() {
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(json(503, "{\"summary\":\"Service unavailable\",\"status_code\":503}")));

        assertThatThrownBy(this::status)
                .isInstanceOfSatisfying(
                        OpenBankingApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(503));
        WIREMOCK.verify(3, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
    }

    @Test
    void aServerErrorOnAReadIsRetriedAndTheSecondAttemptPasses() {
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(502))
                .willSetStateTo("up"));
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .inScenario("flaky")
                .whenScenarioStateIs("up")
                .willReturn(json(200, Stubs.requisition(REQ, "LN", "r", List.of(ACC)))));

        status();

        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
    }

    @Test
    void aClientErrorIsNeverRetried() {
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(json(404, "{\"summary\":\"Not found\",\"detail\":\"Not found.\",\"status_code\":404}")));

        assertThatThrownBy(this::status)
                .isInstanceOfSatisfying(
                        OpenBankingApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(404));
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aServerErrorOnACreatingPostIsNotRetriedBecauseTheOutcomeIsUnknown() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(200, "{\"count\":0,\"next\":null,\"previous\":null,\"results\":[]}")));
        Stubs.gcCreateAgreement();
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_CREATE,
                        JOB,
                        "institution",
                        INST,
                        "redirect",
                        "https://app.example.com/done"))
                .isInstanceOfSatisfying(
                        OpenBankingApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(503));

        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aThrottledCreatingPostIsRetriedBecauseNothingWasCreated() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(200, "{\"count\":0,\"next\":null,\"previous\":null,\"results\":[]}")));
        Stubs.gcCreateAgreement();
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("post429")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("post429")
                .whenScenarioStateIs("ok")
                .willReturn(json(201, Stubs.requisition(REQ, "CR", "operaton-pi-1-job-1-askConsent-1", List.of()))));

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                JOB,
                "institution",
                INST,
                "redirect",
                "https://app.example.com/done");

        assertThat(result).containsEntry("consentId", REQ);
        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));
    }

    @Test
    void aRetriedJobReusesTheRequisitionWhoseAnswerWasLostInsteadOfCreatingASecondOne() {
        String reference = "operaton-pi-1-job-1-askConsent-1";
        Stubs.gcCreateAgreement();
        // attempt 1: the provider creates the requisition, the connection dies before the answer arrives
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("lost")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, "{\"count\":0,\"next\":null,\"previous\":null,\"results\":[]}")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("lost")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
                .willSetStateTo("created"));
        // attempt 2 (the job's retry): the list now holds it
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .inScenario("lost")
                .whenScenarioStateIs("created")
                .willReturn(json(
                        200,
                        "{\"count\":1,\"next\":null,\"previous\":null,\"results\":["
                                + Stubs.requisition(REQ, "CR", reference, List.of()) + "]}")));

        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_CREATE,
                        JOB,
                        "institution",
                        INST,
                        "redirect",
                        "https://app.example.com/done"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("outcome is unknown");

        Map<String, Object> second = run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                JOB,
                "institution",
                INST,
                "redirect",
                "https://app.example.com/done");

        assertThat(second).containsEntry("consentId", REQ).containsEntry("idempotentReplayed", true);
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));
        assertThat(AGR).isNotBlank();
    }

    @Test
    void anAnswerThatDoesNotArriveInTimeFailsWithoutWaitingForeverAndIsRetriedForReads() {
        config.setRequestTimeout(Duration.ofMillis(300));
        config.setMaxRetries(1);
        registry = Stubs.registry("bank", config, sleeper);
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(
                        json(200, Stubs.requisition(REQ, "LN", "r", List.of())).withFixedDelay(2000)));

        long start = System.nanoTime();
        assertThatThrownBy(this::status)
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("HttpTimeoutException")
                .hasMessageContaining("check the network and the timeouts");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
    }

    @Test
    void aBodyThatStallsAfterTheHeadersIsCutOffByTheSameTimeout() {
        config.setRequestTimeout(Duration.ofMillis(400));
        config.setMaxRetries(0);
        registry = Stubs.registry("bank", config, sleeper);
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(json(200, Stubs.requisition(REQ, "LN", "r", List.of(ACC)))
                        .withChunkedDribbleDelay(8, 4000)));

        long start = System.nanoTime();
        assertThatThrownBy(this::status).isInstanceOf(OpenBankingException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void anAnswerLargerThanTheCapIsRefusedNotBuffered() {
        config.setMaxResponseBytes(200);
        registry = Stubs.registry("bank", config, sleeper);
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(json(200, Stubs.requisition(REQ, "LN", "r", List.of(ACC)) + " ".repeat(500))));

        assertThatThrownBy(this::status)
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("larger than the allowed 200 bytes");
    }

    @Test
    void anAnswerOfExactlyMaxResponseBytesPassesAndOneByteMoreFails() {
        String body = Stubs.requisition(REQ, "LN", "r", List.of(ACC));
        String exact = body + " ".repeat(50);
        int max = exact.getBytes(StandardCharsets.UTF_8).length;
        config.setMaxResponseBytes(max);
        registry = Stubs.registry("bank", config, sleeper);

        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH)).willReturn(json(200, exact)));
        assertThat(run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                .containsEntry("status", "LINKED");

        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH)).willReturn(json(200, exact + " ")));
        assertThatThrownBy(this::status)
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("larger than the allowed " + max + " bytes");
    }

    @Test
    void anAnswerThatIsNoJsonObjectFailsLoudlyWithoutEchoingTheBody() {
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(aResponse().withStatus(200).withBody("<html>secret-in-body</html>")));

        assertThatThrownBy(this::status)
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("no JSON object")
                .hasMessageNotContaining("secret-in-body");
    }

    @Test
    void aMissingFieldInAnAnswerFailsLoudlyInsteadOfBecomingADefault() {
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH)).willReturn(json(200, "{\"id\":\"" + REQ + "\"}")));

        assertThatThrownBy(this::status)
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("status");
    }

    @Test
    void hostileAmountsAreRefused() {
        Stubs.gcRequisition(REQ, "LN", "r", List.of(ACC));
        for (String amount : new String[] {"\"1e999999\"", "\"abc\"", "\"1.0.0\"", "null", "1e999999"}) {
            WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/balances/"))
                    .willReturn(json(
                            200,
                            "{\"balances\":[{\"balanceAmount\":{\"amount\":" + amount
                                    + ",\"currency\":\"EUR\"},\"balanceType\":\"closingBooked\"}]}")));
            assertThatThrownBy(() -> run(registry, OpenBankingAction.BALANCES_READ, "consentId", REQ, "accountId", ACC))
                    .as(amount)
                    .isInstanceOf(OpenBankingException.class)
                    .hasMessageNotContaining(Stubs.SECRET_KEY);
        }
    }

    @Test
    void theOperationDeadlineStopsRetriesAcrossCalls() {
        config.setMaxCallDuration(Duration.ofSeconds(5));
        config.setMaxOperationDuration(Duration.ofSeconds(5));
        config.setMaxRetryWait(Duration.ofSeconds(5));
        config.setMaxRetries(10);
        registry = Stubs.registry("bank", config, sleeper);
        WIREMOCK.stubFor(get(urlPathEqualTo(REQUISITION_PATH))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "4")));

        assertThatThrownBy(this::status).isInstanceOf(OpenBankingApiException.class);

        // 4 s fits the 5 s budget once with a 5 s attempt timeout? it does not: no retry that could pass the budget
        assertThat(sleeper.waits).isEmpty();
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(REQUISITION_PATH)));
    }

    @Test
    void theErrorOfAFailedTokenCallNeverContainsTheSecrets() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v2/token/new/"))
                .willReturn(aResponse().withStatus(500).withBody("{\"detail\":\"" + Stubs.SECRET_KEY + "\"}")));

        assertThatThrownBy(this::status)
                .isInstanceOf(OpenBankingApiException.class)
                .hasMessageNotContaining(Stubs.SECRET_KEY)
                .hasMessageNotContaining(Stubs.SECRET_ID);
    }
}
