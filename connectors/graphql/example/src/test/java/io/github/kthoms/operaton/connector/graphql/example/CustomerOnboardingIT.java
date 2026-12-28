/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.example;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the onboarding process end to end against PostgreSQL, with WireMock standing in for the GraphQL backend (the
 * example is about calling a GraphQL endpoint of some application, which has no image to start; WireMock answers from
 * the mappings in {@code example/wiremock/mappings}, the same files compose.yaml mounts, in the shapes of GraphQL over
 * HTTP: {@code data}, {@code errors}, a {@code null} lookup result). The connector's own tests run against a real
 * GraphQL server.
 */
@SpringBootTest
@Testcontainers
class CustomerOnboardingIT {

    static final WireMockServer BACKEND =
            new WireMockServer(wireMockConfig().dynamicPort().usingFilesUnderDirectory("wiremock"));

    static {
        BACKEND.start();
        Runtime.getRuntime().addShutdownHook(new Thread(BACKEND::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void backendProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.graphql.endpoints.backend.url",
                () -> "http://localhost:" + BACKEND.port() + "/graphql");
        registry.add("operaton.extensions.connector.graphql.endpoints.backend.token", () -> "demo-token");
    }

    @Autowired
    OnboardingService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void clearRequests() {
        BACKEND.resetRequests();
    }

    private Object variable(String processInstanceId, String name) {
        var variable = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult();
        return variable == null ? null : variable.getValue();
    }

    /** Starts an onboarding and waits for the job executor to run the process to its end. */
    private String onboardAndFinish(String email, String plan) {
        String id = service.onboard(email, plan);
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceId(id)
                                .count())
                        .isZero());
        return id;
    }

    private List<String> ended(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    @Test
    void aKnownCustomerGetsAnAccount() {
        String id = onboardAndFinish("ada@acme.example", "PRO");

        assertThat(ended(id)).contains("account-created").doesNotContain("account-rejected", "customer-unknown");
        assertThat(variable(id, "customerId")).isEqualTo("C-1");
        assertThat(variable(id, "customerName")).isEqualTo("Ada Lovelace");
        assertThat(variable(id, "accountId")).isEqualTo("A-1001");
        BACKEND.verify(postRequestedFor(urlEqualTo("/graphql"))
                .withHeader("Authorization", equalTo("Bearer demo-token"))
                .withRequestBody(equalToJson(
                        "{\"operationName\":\"FindCustomer\",\"variables\":{\"email\":\"ada@acme.example\"}}",
                        true,
                        true)));
        BACKEND.verify(postRequestedFor(urlEqualTo("/graphql"))
                .withRequestBody(equalToJson(
                        "{\"operationName\":\"CreateAccount\",\"variables\":{\"input\":{\"customerId\":\"C-1\",\"plan\":\"PRO\"}}}",
                        true,
                        true)));
    }

    @Test
    void anUnknownCustomerEndsTheProcessWithoutAMutation() {
        String id = onboardAndFinish("nobody@nowhere.example", "PRO");

        assertThat(ended(id)).contains("customer-unknown").doesNotContain("account-created", "account-rejected");
        assertThat(variable(id, "customerId")).isNull();
        BACKEND.verify(
                0,
                postRequestedFor(urlEqualTo("/graphql"))
                        .withRequestBody(equalToJson("{\"operationName\":\"CreateAccount\"}", true, true)));
    }

    @Test
    void aGraphqlErrorOfTheMutationBecomesABpmnErrorWithTheErrorList() {
        String id = onboardAndFinish("blocked@globex.example", "PRO");

        assertThat(ended(id)).contains("account-rejected").doesNotContain("account-created");
        assertThat(variable(id, "errorCode")).isEqualTo("GRAPHQL_ERRORS");
        assertThat(variable(id, "errorList").toString())
                .startsWith("1 GraphQL error(s); first: ")
                .contains("Customer is blocked");
        assertThat(variable(id, "accountId")).isNull();
    }

    @Test
    void anEmailAddressCannotChangeTheQuery() {
        String malicious =
                "x\") { id } } mutation { createAccount(input: {customerId: \"C-1\", plan: \"free\"}) { id } } #";

        String id = onboardAndFinish(malicious, "PRO");

        // one variable value: the lookup finds nobody and the injected mutation never reaches the backend
        assertThat(ended(id)).contains("customer-unknown");
        BACKEND.verify(
                1,
                postRequestedFor(urlEqualTo("/graphql"))
                        .withRequestBody(equalToJson("{\"operationName\":\"FindCustomer\"}", true, true)));
        BACKEND.verify(
                0,
                postRequestedFor(urlEqualTo("/graphql"))
                        .withRequestBody(equalToJson("{\"operationName\":\"CreateAccount\"}", true, true)));
    }
}
