/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the deployment-incident process end to end: the trigger and the resolve events go to a
 * WireMock server standing in for the hosted PagerDuty API, the process on PostgreSQL.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class DeploymentIncidentIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    static final WireMockServer PAGERDUTY = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        PAGERDUTY.start();
        Runtime.getRuntime().addShutdownHook(new Thread(PAGERDUTY::stop));
    }

    @DynamicPropertySource
    static void pagerDutyProperties(DynamicPropertyRegistry registry) {
        registry.add("pagerduty.base-url", () -> "http://localhost:" + PAGERDUTY.port());
        registry.add("pagerduty.routing-key", () -> "abc123def456ghi789jkl012mno345pq");
    }

    @AfterAll
    static void stopPagerDuty() {
        PAGERDUTY.stop();
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @BeforeEach
    void stubPagerDuty() {
        PAGERDUTY.resetAll();
        PAGERDUTY.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"deploy-42\"}")));
    }

    @Test
    void pagesInvestigateAndResolvesWithOneDedupKey() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "deployment-incident",
                Map.of("summary", "Deployment of order-service 4.2 failed", "deploymentId", "deploy-42"));

        PAGERDUTY.verify(postRequestedFor(urlEqualTo("/v2/enqueue"))
                .withRequestBody(matchingJsonPath("$.event_action", equalTo("trigger")))
                .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("deploy-42")))
                .withRequestBody(
                        matchingJsonPath("$.payload.custom_details.deploymentId", equalTo("deploy-42"))));

        Task task = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        taskService.complete(task.getId());

        PAGERDUTY.verify(postRequestedFor(urlEqualTo("/v2/enqueue"))
                .withRequestBody(matchingJsonPath("$.event_action", equalTo("resolve")))
                .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("deploy-42"))));
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }
}
