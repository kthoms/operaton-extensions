/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pushnotifications.delegate.PushSendDelegate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * The connector and the delegate in a real embedded engine against FCM and APNs stubs: round 1 (the happy paths), round 2
 * (bad input, which never reaches a provider) and round 3 (provider failures, job retries, no duplicate send).
 */
class PushEngineTest extends AbstractPushEngineTest {

    static final List<String> TOKENS = List.of("t1", "t2", "t3");

    @BeforeEach
    void deployModels() {
        deploy(
                "push-connector",
                "push-connector-async",
                "push-connector-incident",
                "push-connector-unknown-param",
                "push-delegate",
                "push-delegate-credential");
    }

    static ArrayList<String> tokens(String... tokens) {
        return new ArrayList<>(List.of(tokens));
    }

    static int requests() {
        return WIREMOCK.getAllServeEvents().size();
    }

    static int sendRequests() {
        return WIREMOCK.findAll(postRequestedFor(urlEqualTo(SEND))).size();
    }

    // ---- round 1: happy path

    @Test
    void theConnectorSendsToFcmAndReturnsTheInvalidTokensToTheProcess() {
        fcmAccepts("t1");
        fcmUnregistered("t2");
        fcmAccepts("t3");

        ProcessInstance instance = start(
                "push-connector",
                "title",
                "Order shipped",
                "body",
                "Order 4711 is on its way",
                "data",
                new java.util.HashMap<>(Map.of("orderId", "4711")),
                "tokens",
                tokens("t1", "t2", "t3"));

        assertThat(variable(instance, "sentCount")).isEqualTo(2);
        assertThat(variable(instance, "invalidCount")).isEqualTo(1);
        assertThat(variable(instance, "failedCount")).isEqualTo(0);
        assertThat(variable(instance, "invalidTokens")).isEqualTo(List.of("t2"));
        assertThat(variable(instance, "failedTokens")).isEqualTo(List.of());
        assertThat(variable(instance, "usedConfig")).isEqualTo("fcm");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> results = (List<Map<String, Object>>) variable(instance, "results");
        assertThat(results).extracting(r -> r.get("token")).containsExactly("t1", "t2", "t3");
        assertThat(results).extracting(r -> r.get("status")).containsExactly("SENT", "INVALID_TOKEN", "SENT");
        assertThat(results.get(0).get("messageId")).isEqualTo("projects/p/messages/t1");
        assertThat(results.get(1).get("errorCode")).isEqualTo("UNREGISTERED");
    }

    @Test
    void theDelegateSendsToApnsSelectedByProviderAndWritesPrefixedVariables() {
        WIREMOCK.stubFor(post(urlEqualTo("/3/device/" + TestSupport.APNS_TOKEN))
                .willReturn(aResponse().withStatus(200).withHeader("apns-id", "id-1")));
        WIREMOCK.stubFor(post(urlEqualTo("/3/device/" + TestSupport.APNS_TOKEN_2))
                .willReturn(aResponse().withStatus(410).withBody("{\"reason\":\"Unregistered\"}")));

        ProcessInstance defaultPrefix = start(
                "push-delegate",
                "provider",
                "apns",
                "body",
                "Order 4711 is on its way",
                "tokens",
                tokens(TestSupport.APNS_TOKEN, TestSupport.APNS_TOKEN_2));

        assertThat(variable(defaultPrefix, "pushProvider")).isEqualTo("apns");
        assertThat(variable(defaultPrefix, "pushConfig")).isEqualTo("ios");
        assertThat(variable(defaultPrefix, "pushSentCount")).isEqualTo(1);
        assertThat(variable(defaultPrefix, "pushInvalidTokens")).isEqualTo(List.of(TestSupport.APNS_TOKEN_2));

        ProcessInstance custom = start(
                "push-delegate",
                "cfg",
                "ios",
                "body",
                "again",
                "tokens",
                tokens(TestSupport.APNS_TOKEN),
                "prefix",
                "notify");
        assertThat(variable(custom, "notifySentCount")).isEqualTo(1);
        assertThat(variable(custom, "pushSentCount")).isNull();
    }

    @Test
    void aSingleTokenGivenAsAStringIsSent() {
        fcmAccepts("only");

        ProcessInstance instance = start("push-connector", "body", "hello", "tokens", "only");

        assertThat(variable(instance, "sentCount")).isEqualTo(1);
    }

    // ---- round 2: bad input never reaches a provider

    @Test
    void invalidInputFailsTheTaskWithTheNameOfTheParameterAndSendsNothing() {
        assertThatThrownBy(() -> start("push-connector", "body", "b", "tokens", tokens()))
                .isInstanceOf(PushNotificationsException.class)
                .hasStackTraceContaining("'tokens' is missing or empty");
        assertThatThrownBy(() -> start("push-connector", "tokens", tokens("t1")))
                .hasStackTraceContaining("'body' is missing or blank");
        assertThatThrownBy(() -> start("push-connector", "body", "b", "tokens", tokens("t1\r\nHost: evil")))
                .hasStackTraceContaining("whitespace or control");
        assertThatThrownBy(() ->
                        start("push-connector", "body", "b", "tokens", tokens("t1"), "data", Map.of("k", List.of())))
                .hasStackTraceContaining("data entry 'k'");
        assertThatThrownBy(() -> start("push-connector", "body", "b", "tokens", tokens("t1"), "cfg", "nope"))
                .hasStackTraceContaining("Unknown push provider configuration 'nope'");
        assertThatThrownBy(() ->
                        start("push-connector", "body", "b", "tokens", tokens("t1"), "cfg", "ios", "provider", "fcm"))
                .hasStackTraceContaining("'ios' is apns, not fcm");
        assertThatThrownBy(() -> start("push-connector", "body", "b", "tokens", tokens("t1"), "provider", "sms"))
                .hasStackTraceContaining("must be fcm or apns");
        assertThatThrownBy(() -> start("push-connector", "body", 5, "tokens", tokens("t1")))
                .hasStackTraceContaining("'body' must be a string");
        assertThat(requests())
                .as("nothing reached a provider, not even the token endpoint")
                .isZero();
    }

    @Test
    void anUnknownConnectorParameterIsRejected() {
        assertThatThrownBy(() -> start("push-connector-unknown-param", "body", "b", "tokens", tokens("t1")))
                .hasStackTraceContaining("Unknown push parameter(s) [priority]");
        assertThat(requests()).isZero();
    }

    @Test
    void theDelegateRefusesACredentialNamedLocalVariableButIgnoresOtherLocals() {
        assertThatThrownBy(() -> start(
                        "push-delegate-credential",
                        "body",
                        "b",
                        "tokens",
                        tokens("t1"),
                        "tok",
                        "s3cret-value-do-not-leak"))
                .hasStackTraceContaining("local variable 'token'")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("s3cret-value-do-not-leak"));
        assertThat(requests()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"private_key", "service-account-json", "test-base-url", "Key_Id", "TEAM-ID", "api_key"})
    void theDelegateRefusesCredentialNamesInEverySpelling(String name) {
        BpmnModelInstance model = Bpmn.createExecutableProcess("push-spelling")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("send")
                .operatonClass(PushSendDelegate.class)
                .operatonInputParameter("body", "b")
                .operatonInputParameter("tokens", "t1")
                .operatonInputParameter(name, "s3cret-value-do-not-leak")
                .endEvent()
                .done();
        engine.manageDeployment(engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("push-spelling.bpmn", model)
                .deploy());

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("push-spelling"))
                .hasStackTraceContaining("local variable '" + name + "'")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("s3cret-value-do-not-leak"));
        assertThat(requests()).isZero();
    }

    // ---- round 3: provider failures and retries

    @Test
    void aRateLimitBeyondMaxRetryWaitFailsTheJobAndEndsInAnIncident() {
        WIREMOCK.stubFor(fcmSendTo("t1")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "31")
                        .withBody("{}")));
        ProcessInstance instance = start("push-connector-incident", "body", "b", "tokens", tokens("t1"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("HTTP 429")
                .hasStackTraceContaining("max-retry-wait of 30 s");

        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult();
        assertThat(failed.getRetries()).isZero();
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident)
                .as(
                        "incidents: %s",
                        engine.getRuntimeService().createIncidentQuery().list())
                .isNotNull();
        assertThat(incident.getIncidentType()).isEqualTo(Incident.FAILED_JOB_HANDLER_TYPE);
        assertThat(incident.getIncidentMessage()).contains("HTTP 429").doesNotContain("t1");
        assertThat(sendRequests()).isEqualTo(1);
        assertThat(EngineConfigs.SLEEPER.waits()).isEmpty();
    }

    @Test
    void aRetriedJobSendsToEveryTokenExactlyOnceWhenTheFirstAttemptSentNothing() {
        WIREMOCK.stubFor(fcmSendTo("t1").willReturn(aResponse().withStatus(503).withBody("{}")));
        fcmAccepts("t2");
        ProcessInstance instance = start("push-connector-async", "body", "b", "tokens", tokens("t1", "t2"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("HTTP 503");
        assertThat(WIREMOCK.findAll(fcmRequestsTo("t2")))
                .as("t2 waits for the retry")
                .isEmpty();
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .jobId(job.getId())
                        .singleResult()
                        .getRetries())
                .isEqualTo(2);

        fcmAccepts("t1");
        engine.getManagementService().executeJob(job.getId());

        assertThat(variable(instance, "sentCount")).isEqualTo(2);
        assertThat(WIREMOCK.findAll(fcmRequestsTo("t2"))).hasSize(1);
        assertThat(WIREMOCK.findAll(fcmRequestsTo("t1")))
                .as("three failed attempts, one accepted")
                .hasSize(3 + 1);
    }

    @Test
    void aFailureAfterATokenWasAcceptedCompletesTheTaskInsteadOfRetryingIntoADuplicate() {
        fcmAccepts("t1");
        WIREMOCK.stubFor(fcmSendTo("t2").willReturn(aResponse().withStatus(500).withBody("{}")));
        fcmAccepts("t3");
        ProcessInstance instance = start("push-connector-async", "body", "b", "tokens", tokens("t1", "t2", "t3"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        engine.getManagementService().executeJob(job.getId());

        assertThat(variable(instance, "sentCount")).isEqualTo(1);
        assertThat(variable(instance, "failedCount")).isEqualTo(2);
        assertThat(variable(instance, "failedTokens")).isEqualTo(List.of("t2", "t3"));
        assertThat(WIREMOCK.findAll(fcmRequestsTo("t1")))
                .as("t1 is never sent twice")
                .hasSize(1);
        assertThat(WIREMOCK.findAll(fcmRequestsTo("t3"))).isEmpty();
    }

    @Test
    void aStalledProviderFailsTheJobWithinTheConfiguredDeadline() {
        WIREMOCK.stubFor(fcmSendTo("t1")
                .willReturn(aResponse().withStatus(200).withFixedDelay(5000).withBody("{}")));
        ProcessInstance instance =
                start("push-connector-async", "cfg", "fcm-slow", "body", "b", "tokens", tokens("t1"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        long start = System.nanoTime();
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("may or may not have been accepted");
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(4000);
    }

    @Test
    void aTokenRequestFailureFailsTheJobWithoutSendingAnything() {
        WIREMOCK.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse().withStatus(400).withBody("{\"error\":\"invalid_grant\"}")));
        ProcessInstance instance =
                start("push-connector-incident", "cfg", "fcm-oauth", "body", "b", "tokens", tokens("t1"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("OAuth2 token request")
                .hasStackTraceContaining("invalid_grant");
        assertThat(sendRequests()).isZero();
    }
}
