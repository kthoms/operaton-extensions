/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricVariableUpdate;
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
 * Runs the loan application process end to end: PostgreSQL for the engine, WireMock with the mappings of
 * {@code wiremock/mappings} (the GoCardless Bank Account Data API in the shapes of its API reference) for the provider,
 * the job executor running the asynchronous connector tasks. The applicant's consent happens at the bank, so the test
 * completes the user task as the clerk would after the applicant is back.
 */
@SpringBootTest
@Testcontainers
class LoanApplicationIT {

    private static final Pattern COUNT = Pattern.compile("\"count\"\\s*:\\s*(\\d+)");

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> gocardless = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("wiremock/mappings")), "/home/wiremock/mappings")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/__admin/mappings").forStatusCode(200));

    @DynamicPropertySource
    static void gocardlessBaseUrl(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.open-banking.connections.bank.test-base-url",
                () -> "http://" + gocardless.getHost() + ":" + gocardless.getMappedPort(8080));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ConsentLinkOutbox outbox;

    private ProcessInstance apply() {
        return apply("SANDBOXFINANCE_SFIN0000");
    }

    private ProcessInstance apply(String institution) {
        return runtimeService.startProcessInstanceByKey(
                "loan-application",
                Map.of(
                        "applicant", "Jane Doe",
                        "amount", "12000",
                        "institution", institution,
                        "redirectUrl", "http://localhost:8080/consent/done",
                        "dateFrom", "2026-03-01"));
    }

    private Task awaitTask(ProcessInstance instance, String taskDefinitionKey) {
        await().atMost(Duration.ofSeconds(60))
                .until(() -> taskService
                                .createTaskQuery()
                                .processInstanceId(instance.getId())
                                .taskDefinitionKey(taskDefinitionKey)
                                .count()
                        == 1);
        return taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey(taskDefinitionKey)
                .singleResult();
    }

    private void awaitFinished(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count()
                        == 1);
    }

    private Object variable(ProcessInstance instance, String name) {
        var value = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private String endEvent(ProcessInstance instance) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .filter(a -> "noneEndEvent".equals(a.getActivityType()))
                .map(a -> a.getActivityId())
                .findFirst()
                .orElseThrow(() -> new AssertionError("the process instance has not reached an end event"));
    }

    /** How often WireMock saw the request: the effect on "the bank" is read from its request journal. */
    private int requestCount(String method, String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://" + gocardless.getHost() + ":"
                        + gocardless.getMappedPort(8080) + "/__admin/requests/count"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"method\":\"" + method + "\",\"url\":\"" + url + "\"}"))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        Matcher matcher = COUNT.matcher(response.body());
        assertThat(matcher.find()).as(response.body()).isTrue();
        return Integer.parseInt(matcher.group(1));
    }

    @Test
    void anApplicantWhoGrantsAccessIsReviewedWithTheirBalancesAndTransactions() throws Exception {
        // the bank container is shared by every test of this class: count this test's own requests
        int requisitionsBefore = requestCount("POST", "/api/v2/requisitions/");
        ProcessInstance instance = apply();

        Task grant = awaitTask(instance, "grantAccess");
        String link = "https://ob.gocardless.com/psd2/start/8126e9fb-93c9-4228-937c-68f0383c2df7/"
                + "SANDBOXFINANCE_SFIN0000";
        assertThat(outbox.sentTo(instance.getId())).isEqualTo(link);
        // the link is a credential for a short time: transient, so neither a variable nor its history holds it
        assertThat(runtimeService.getVariables(instance.getId())).doesNotContainKey("consentLink");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .list())
                .isNotEmpty()
                .noneSatisfy(v -> assertThat(v.getValue()).isEqualTo(link));
        assertThat(historyService
                        .createHistoricDetailQuery()
                        .processInstanceId(instance.getId())
                        .variableUpdates()
                        .list())
                .isNotEmpty()
                .noneSatisfy(
                        d -> assertThat(((HistoricVariableUpdate) d).getValue()).isEqualTo(link));
        taskService.complete(grant.getId());

        Task review = awaitTask(instance, "reviewApplication");
        assertThat(variable(instance, "consentStatus")).isEqualTo("LINKED");
        assertThat(variable(instance, "accountIds")).isEqualTo("3fa85f64-5717-4562-b3fc-2c963f66afa6");
        assertThat(variable(instance, "bookedBalance")).isEqualTo("1305.50");
        assertThat(variable(instance, "availableBalance")).isEqualTo("1200.00");
        assertThat(variable(instance, "currency")).isEqualTo("EUR");
        assertThat(variable(instance, "transactionCount")).isEqualTo(3);
        // the clerk's figures: the booked credits and debits of wiremock/mappings/08-transactions.json
        assertThat(variable(instance, "bookedIncoming")).isEqualTo("2500.00");
        assertThat(variable(instance, "bookedOutgoing")).isEqualTo("45.10");
        // the list itself (counterparties, descriptions, references) is transient: never a variable or history
        assertThat(runtimeService.getVariables(instance.getId())).doesNotContainKey("transactions");
        assertThat(variable(instance, "transactions")).isNull();
        assertThat(historyService
                        .createHistoricDetailQuery()
                        .processInstanceId(instance.getId())
                        .variableUpdates()
                        .list())
                .noneSatisfy(d -> assertThat(((HistoricVariableUpdate) d).getVariableName())
                        .isEqualTo("transactions"));
        assertThat(requestCount("POST", "/api/v2/requisitions/") - requisitionsBefore)
                .isEqualTo(1);
        taskService.complete(review.getId(), Map.of("approved", true));

        awaitFinished(instance);
        assertThat(endEvent(instance)).isEqualTo("approved");
    }

    @Test
    void aDeclinedReviewEndsTheApplicationAsDeclined() {
        ProcessInstance instance = apply();
        taskService.complete(awaitTask(instance, "grantAccess").getId());

        taskService.complete(awaitTask(instance, "reviewApplication").getId(), Map.of("approved", false));

        awaitFinished(instance);
        assertThat(endEvent(instance)).isEqualTo("declined");
    }

    /** The WireMock bank answers a requisition of {@code DEMO_NO_CONSENT} with status RJ (rejected). */
    @Test
    void anApplicantWhoDoesNotGrantAccessEndsAsNoBankAccess() {
        ProcessInstance instance = apply("DEMO_NO_CONSENT");
        taskService.complete(awaitTask(instance, "grantAccess").getId());

        awaitFinished(instance);

        assertThat(endEvent(instance)).isEqualTo("noConsent");
        assertThat(variable(instance, "consentStatus")).isEqualTo("REJECTED");
        assertThat(variable(instance, "consentId")).isEqualTo("c5a1d3e2-7b44-4f0e-9a10-0d2f6b8e1a01");
        // nothing was read from the bank
        assertThat(variable(instance, "accountIds")).isNull();
        assertThat(variable(instance, "bookedBalance")).isNull();
    }

    /**
     * The WireMock bank answers the first read of the requisition of {@code DEMO_CONSENT_EXPIRES} with status LN and
     * every later read with EX (a WireMock scenario): the consent is granted at "Check consent" and has run out at
     * "List accounts", whose {@code bpmnErrorOn=CONSENT_EXPIRED} turns that into the BPMN error the boundary event
     * catches.
     */
    @Test
    void aConsentThatRunsOutBeforeTheDataIsReadEndsAsConsentExpired() {
        ProcessInstance instance = apply("DEMO_CONSENT_EXPIRES");
        taskService.complete(awaitTask(instance, "grantAccess").getId());

        awaitFinished(instance);

        assertThat(endEvent(instance)).isEqualTo("consentExpired");
        assertThat(variable(instance, "consentStatus")).isEqualTo("LINKED");
        assertThat(variable(instance, "accountIds")).isNull();
        assertThat(variable(instance, "bookedBalance")).isNull();
        // a BPMN error, not a failed job: no incident was left
        assertThat(historyService
                        .createHistoricIncidentQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }
}
