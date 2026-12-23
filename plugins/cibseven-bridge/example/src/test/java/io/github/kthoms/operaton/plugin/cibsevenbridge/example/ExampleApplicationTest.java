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
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Runs the order process end to end: it sends exactly one mail (subject {@code Order 42}, to {@code ada@example.org}),
 * which arrives at the mail server, and the reactor subscriber sees the order's end event exactly once.
 */
@SpringBootTest
@Testcontainers
class ExampleApplicationTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.21")
            .withExposedPorts(1025, 8025)
            .waitingFor(Wait.forHttp("/readyz").forPort(8025).withStartupTimeout(Duration.ofSeconds(60)));

    @DynamicPropertySource
    static void mailServer(DynamicPropertyRegistry registry) {
        registry.add("camunda.bpm.plugin.mail.smtp.host", MAILPIT::getHost);
        registry.add("camunda.bpm.plugin.mail.smtp.port", () -> MAILPIT.getMappedPort(1025));
    }

    @Autowired
    OrderController orders;

    @Autowired
    ProcessEndCounter processEnds;

    @Autowired
    HistoryService historyService;

    @Test
    void orderSendsOneConfirmationMailAndEndsOnce() throws Exception {
        String instanceId = orders.placeOrder("42", "ada@example.org");

        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instanceId)
                        .finished()
                        .count())
                .isEqualTo(1);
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
