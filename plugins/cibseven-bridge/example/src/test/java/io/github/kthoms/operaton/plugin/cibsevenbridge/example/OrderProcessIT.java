/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The order process end to end over HTTP: the starter deploys the process, the order is placed with a POST, the process
 * ends with its variables, exactly one mail (subject {@code Order 42}, to {@code ada@example.org}) arrives at Mailpit,
 * and the reactor subscriber sees the order's end event exactly once.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class OrderProcessIT {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withTmpFs(Map.of("/var/lib/postgresql/data", "rw"))
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.21")
            .withExposedPorts(1025, 8025)
            .waitingFor(Wait.forHttp("/readyz").forPort(8025).withStartupTimeout(Duration.ofSeconds(60)));

    @DynamicPropertySource
    static void mailServer(DynamicPropertyRegistry registry) {
        registry.add("camunda.bpm.plugin.mail.smtp.host", MAILPIT::getHost);
        registry.add("camunda.bpm.plugin.mail.smtp.port", () -> MAILPIT.getMappedPort(1025));
    }

    @LocalServerPort
    int port;

    @Autowired
    RepositoryService repositoryService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ProcessEndCounter processEnds;

    @Test
    void orderSendsOneConfirmationMailAndEndsOnce() throws Exception {
        assertThat(repositoryService
                        .createProcessDefinitionQuery()
                        .processDefinitionKey("order-process")
                        .count())
                .isEqualTo(1);

        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(
                                URI.create("http://localhost:" + port + "/orders/42?customerEmail=ada@example.org"))
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        String instanceId = response.body();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            HistoricProcessInstance instance = historyService
                    .createHistoricProcessInstanceQuery()
                    .processInstanceId(instanceId)
                    .singleResult();
            assertThat(instance.getEndTime()).isNotNull();
            assertThat(instance.getEndActivityId()).isEqualTo("order-confirmed");
            assertThat(instance.getBusinessKey()).isEqualTo("42");
        });
        assertThat(variable(instanceId, "orderId")).isEqualTo("42");
        assertThat(variable(instanceId, "customerEmail")).isEqualTo("ada@example.org");

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode messages = messages();
            assertThat(messages.get("total").asInt()).isEqualTo(1);
            JsonNode mail = messages.get("messages").get(0);
            assertThat(mail.get("Subject").asText()).isEqualTo("Order 42");
            assertThat(mail.get("To")).hasSize(1);
            assertThat(mail.get("To").get(0).get("Address").asText()).isEqualTo("ada@example.org");
        });
        assertThat(processEnds.ended()).isEqualTo(1);
    }

    private Object variable(String instanceId, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instanceId)
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private static JsonNode messages() throws Exception {
        HttpResponse<String> response = HTTP.send(
                HttpRequest.newBuilder(URI.create(
                                "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + "/api/v1/messages"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }
}
