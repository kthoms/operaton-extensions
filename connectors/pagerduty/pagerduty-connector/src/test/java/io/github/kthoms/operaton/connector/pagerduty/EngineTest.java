/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The connector and the delegate run from BPMN in an embedded engine against WireMock. */
class EngineTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("pagerduty-test");
    }

    private static void stubSuccess() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"k-1\"}")));
    }

    @Test
    void connectorTriggersWithTheProcessInstanceIdAsDedupKey() {
        stubSuccess();

        ProcessInstance instance =
                start("pagerduty-trigger", Map.of("summary", "Deployment failed", "deploymentId", "deploy-1"));

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/enqueue"))
                .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                .withRequestBody(matchingJsonPath("$.event_action", equalTo("trigger")))
                .withRequestBody(matchingJsonPath("$.dedup_key", equalTo(instance.getId())))
                .withRequestBody(matchingJsonPath("$.payload.summary", equalTo("Deployment failed")))
                .withRequestBody(matchingJsonPath("$.payload.source", equalTo("deployment")))
                .withRequestBody(matchingJsonPath("$.payload.severity", equalTo("critical")))
                .withRequestBody(matchingJsonPath("$.payload.custom_details.deploymentId", equalTo("deploy-1"))));
        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
        assertThat(variable(instance, "pdDedupKey")).isEqualTo("k-1");
    }

    @Test
    void delegateResolvesAndWritesTheResultVariables() {
        stubSuccess();

        ProcessInstance instance = start("pagerduty-delegate", Map.of("dedupKey", "incident-7", "prefix", "pd"));

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/enqueue"))
                .withRequestBody(matchingJsonPath("$.event_action", equalTo("resolve")))
                .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("incident-7"))));
        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
        assertThat(variable(instance, "pdMessage")).isEqualTo("Event processed");
    }

    @Test
    void aRejectedEventFailsTheJobWithTheHttpStatus() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"invalid event\",\"message\":\"Event object is invalid\"}")));

        assertThatThrownBy(() ->
                        start("pagerduty-trigger", Map.of("summary", "Deployment failed", "deploymentId", "deploy-1")))
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("Event object is invalid");
    }
}
