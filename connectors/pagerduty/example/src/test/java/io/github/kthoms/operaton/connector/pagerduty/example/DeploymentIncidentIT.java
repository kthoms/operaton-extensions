/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.example;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.WireMock;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the deployment-incident process end to end: PostgreSQL and a WireMock container that stands in
 * for the hosted PagerDuty Events API (there is no PagerDuty emulator image) and loads the same
 * {@code wiremock/mappings} as {@code compose.yaml}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class DeploymentIncidentIT {

    static final String ROUTING_KEY = "abc123def456ghi789jkl012mno345pq";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> pagerduty = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withExposedPorts(8080)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("wiremock", "mappings").toAbsolutePath()),
                    "/home/wiremock/mappings")
            .waitingFor(Wait.forHttp("/__admin/health").forStatusCode(200));

    @DynamicPropertySource
    static void pagerDutyProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.pagerduty.base-url",
                () -> "http://" + pagerduty.getHost() + ":" + pagerduty.getMappedPort(8080));
        registry.add("operaton.extensions.connector.pagerduty.routing-key", () -> ROUTING_KEY);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    WireMock wiremock;

    @BeforeEach
    void resetJournal() {
        wiremock = new WireMock(pagerduty.getHost(), pagerduty.getMappedPort(8080));
        wiremock.resetRequests();
    }

    private Object historicVariable(String instanceId, String name) {
        HistoricVariableInstance variable = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instanceId)
                .variableName(name)
                .singleResult();
        assertThat(variable).as("historic variable %s", name).isNotNull();
        return variable.getValue();
    }

    @Test
    void pagesInvestigateAndResolvesWithOneDedupKey() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "deployment-incident",
                Map.of("summary", "Deployment of order-service 4.2 failed", "deploymentId", "deploy-42"));

        wiremock.verifyThat(
                1,
                postRequestedFor(urlEqualTo("/v2/enqueue"))
                        .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                        .withRequestBody(matchingJsonPath("$.event_action", equalTo("trigger")))
                        .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("deploy-42")))
                        .withRequestBody(matchingJsonPath(
                                "$.payload.summary", equalTo("Deployment of order-service 4.2 failed")))
                        .withRequestBody(matchingJsonPath("$.payload.source", equalTo("operaton-deployment")))
                        .withRequestBody(matchingJsonPath("$.payload.severity", equalTo("critical")))
                        .withRequestBody(
                                matchingJsonPath("$.payload.custom_details.deploymentId", equalTo("deploy-42"))));

        Task task = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("investigate");
        taskService.complete(task.getId());

        wiremock.verifyThat(
                1,
                postRequestedFor(urlEqualTo("/v2/enqueue"))
                        .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                        .withRequestBody(matchingJsonPath("$.event_action", equalTo("resolve")))
                        .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("deploy-42"))));

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("end")
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(historicVariable(instance.getId(), "pageStatus")).isEqualTo("success");
        assertThat(historicVariable(instance.getId(), "resolveStatus")).isEqualTo("success");
        assertThat(historicVariable(instance.getId(), "resolveMessage")).isEqualTo("Event processed");
        assertThat(historicVariable(instance.getId(), "resolveDedupKey")).isEqualTo("deploy-42");
    }

    @Test
    void anEventPagerDutyRejectsFailsTheServiceTaskWithTheOperationAndHttp400() {
        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey(
                        "deployment-incident",
                        Map.of("summary", "Deployment of order-service 4.3 failed", "deploymentId", "deploy-rejected")))
                .hasStackTraceContaining("PagerDuty trigger failed with HTTP 400")
                .hasStackTraceContaining("Event object is invalid")
                .hasStackTraceContaining("not retryable");

        // a 400 is not retried: exactly one request reached PagerDuty, and the failed start left no instance
        wiremock.verifyThat(
                1,
                postRequestedFor(urlEqualTo("/v2/enqueue"))
                        .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("deploy-rejected"))));
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .variableValueEquals("deploymentId", "deploy-rejected")
                        .count())
                .isZero();
    }

    @Test
    void aRateLimitedEventIsRetriedInsideTheCallAndThenFailsTheServiceTaskAsRetryable() {
        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey(
                        "deployment-incident",
                        Map.of(
                                "summary",
                                "Deployment of order-service 4.4 failed",
                                "deploymentId",
                                "deploy-throttled")))
                .hasStackTraceContaining("PagerDuty trigger failed with HTTP 429")
                .hasStackTraceContaining("(retryable)");

        // the default max-retries is 2: the call and two retries reached PagerDuty, and the failed start left no
        // instance
        wiremock.verifyThat(
                3,
                postRequestedFor(urlEqualTo("/v2/enqueue"))
                        .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("deploy-throttled"))));
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .variableValueEquals("deploymentId", "deploy-throttled")
                        .count())
                .isZero();
    }
}
