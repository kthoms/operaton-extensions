/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.connector.hubspot.example.OnboardingService.SignUp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.Incident;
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

/**
 * Runs the customer onboarding end to end against PostgreSQL, with a WireMock container standing in
 * for HubSpot. There is no HubSpot emulator image, so the stubs follow the CRM API reference
 * (batch upsert, search, create, default associations and the error body) and the test registers
 * them through the container's admin API.
 */
@SpringBootTest
@Testcontainers
class CustomerOnboardingIT {

    static final String UPSERT = "/crm/v3/objects/contacts/batch/upsert";
    static final String COMPANY_SEARCH = "/crm/v3/objects/companies/search";
    static final String COMPANY_CREATE = "/crm/v3/objects/companies";
    static final String DEAL_CREATE = "/crm/v3/objects/deals";
    static final String CONTACT_TO_COMPANY = "/crm/v4/objects/contacts/101/associations/default/companies/202";
    static final String DEAL_TO_CONTACT = "/crm/v4/objects/deals/303/associations/default/contacts/101";
    static final String TOKEN = "it-private-app-token";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            // the data directory in memory: no anonymous Docker volume is left behind by every test run
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> hubspot = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/__admin/health").forStatusCode(200));

    @DynamicPropertySource
    static void hubspot(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.hubspot.accounts.crm.";
        registry.add(prefix + "base-url", () -> "http://" + hubspot.getHost() + ":" + hubspot.getMappedPort(8080));
        registry.add(prefix + "access-token", () -> TOKEN);
        registry.add(prefix + "retry-delay", () -> "PT0.01S");
    }

    @Autowired
    OnboardingService onboarding;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    WireMock stub;

    static final SignUp ADA = new SignUp(
            "ada@analytical-engines.example",
            "Ada",
            "Lovelace",
            "Analytical Engines Ltd",
            "analytical-engines.example",
            "Team",
            12_000);

    @BeforeEach
    void stubHubSpot() {
        stub = new WireMock(hubspot.getHost(), hubspot.getMappedPort(8080));
        stub.resetMappings();
        stub.resetRequests();
        stub.register(post(urlEqualTo(UPSERT)).willReturn(json(200, upsertAnswer(true))));
        stub.register(post(urlEqualTo(COMPANY_SEARCH)).willReturn(json(200, "{\"total\":0,\"results\":[]}")));
        stub.register(post(urlEqualTo(COMPANY_CREATE))
                .willReturn(json(201, record("202", "{\"name\":\"Analytical Engines Ltd\"}"))));
        stub.register(post(urlEqualTo(DEAL_CREATE))
                .willReturn(json(201, record("303", "{\"dealname\":\"Analytical Engines Ltd - Team\"}"))));
        stub.register(put(urlEqualTo(CONTACT_TO_COMPANY)).willReturn(json(200, "{\"labels\":[]}")));
        stub.register(put(urlEqualTo(DEAL_TO_CONTACT)).willReturn(json(200, "{\"labels\":[]}")));
    }

    @Test
    void aNewCustomerGetsAContactACompanyADealAndTheAssociations() {
        String id = submitAndAwaitEnd(ADA);

        assertThat(endedActivities(id))
                .contains(
                        "upsertContact",
                        "findCompany",
                        "createCompany",
                        "associateContactCompany",
                        "createDeal",
                        "associateDealContact",
                        "customerOnboarded");
        assertThat(variable(id, "contactId")).isEqualTo("101");
        assertThat(variable(id, "contactCreated")).isEqualTo(true);
        assertThat(variable(id, "companyId")).isEqualTo("202");
        assertThat(variable(id, "dealId")).isEqualTo("303");
        stub.verifyThat(
                1,
                postRequestedFor(urlEqualTo(UPSERT))
                        .withHeader("Authorization", equalTo("Bearer " + TOKEN))
                        .withRequestBody(equalToJson("{\"inputs\":[{\"idProperty\":\"email\","
                                + "\"id\":\"ada@analytical-engines.example\",\"properties\":{\"firstname\":\"Ada\","
                                + "\"lastname\":\"Lovelace\",\"lifecyclestage\":\"lead\"}}]}")));
        stub.verifyThat(
                1,
                postRequestedFor(urlEqualTo(COMPANY_SEARCH))
                        .withRequestBody(equalToJson("{\"filterGroups\":[{\"filters\":[{\"propertyName\":\"domain\","
                                + "\"operator\":\"EQ\",\"value\":\"analytical-engines.example\"}]}],"
                                + "\"properties\":[\"name\",\"domain\"],\"limit\":1}")));
        stub.verifyThat(
                1,
                postRequestedFor(urlEqualTo(COMPANY_CREATE))
                        .withRequestBody(equalToJson("{\"properties\":{\"name\":\"Analytical Engines Ltd\","
                                + "\"domain\":\"analytical-engines.example\"}}")));
        stub.verifyThat(
                1,
                postRequestedFor(urlEqualTo(DEAL_CREATE))
                        .withRequestBody(
                                equalToJson(
                                        "{\"properties\":{\"dealname\":\"Analytical Engines Ltd - Team\","
                                                + "\"pipeline\":\"default\",\"dealstage\":\"appointmentscheduled\",\"amount\":12000}}")));
        stub.verifyThat(1, putRequestedFor(urlEqualTo(CONTACT_TO_COMPANY)));
        stub.verifyThat(1, putRequestedFor(urlEqualTo(DEAL_TO_CONTACT)));
    }

    @Test
    void aKnownCompanyIsNotCreatedAgain() {
        stub.register(post(urlEqualTo(COMPANY_SEARCH))
                .atPriority(1)
                .willReturn(json(
                        200,
                        "{\"total\":1,\"results\":[" + record("202", "{\"name\":\"Analytical Engines Ltd\"}") + "]}")));

        String id = submitAndAwaitEnd(ADA);

        assertThat(endedActivities(id))
                .contains("associateContactCompany", "customerOnboarded")
                .doesNotContain("createCompany");
        assertThat(variable(id, "companyId")).isEqualTo("202");
        stub.verifyThat(0, postRequestedFor(urlEqualTo(COMPANY_CREATE)));
        stub.verifyThat(1, putRequestedFor(urlEqualTo(CONTACT_TO_COMPANY)));
    }

    @Test
    void aSignUpSubmittedTwiceUpdatesTheSameContact() {
        stub.register(post(urlEqualTo(UPSERT))
                .atPriority(1)
                .inScenario("sign-up")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, upsertAnswer(true)))
                .willSetStateTo("known"));
        stub.register(post(urlEqualTo(UPSERT))
                .atPriority(1)
                .inScenario("sign-up")
                .whenScenarioStateIs("known")
                .willReturn(json(200, upsertAnswer(false))));

        String first = submitAndAwaitEnd(ADA);
        String second = submitAndAwaitEnd(ADA);

        assertThat(variable(first, "contactCreated")).isEqualTo(true);
        assertThat(variable(second, "contactCreated")).isEqualTo(false);
        assertThat(variable(second, "contactId")).isEqualTo(variable(first, "contactId"));
        // the contact is only ever written by the upsert, never by a plain create
        stub.verifyThat(2, postRequestedFor(urlEqualTo(UPSERT)));
        stub.verifyThat(0, postRequestedFor(urlEqualTo("/crm/v3/objects/contacts")));
    }

    @Test
    void aRateLimitedUpsertWaitsForRetryAfterAndGoesOn() {
        stub.register(post(urlEqualTo(UPSERT))
                .atPriority(1)
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(
                        aResponse()
                                .withStatus(429)
                                .withHeader("Content-Type", "application/json")
                                .withHeader("Retry-After", "1")
                                .withBody(
                                        "{\"status\":\"error\",\"message\":\"You have reached your secondly limit.\","
                                                + "\"errorType\":\"RATE_LIMIT\",\"correlationId\":\"c-1\",\"policyName\":\"SECONDLY\"}"))
                .willSetStateTo("open"));

        String id = submitAndAwaitEnd(ADA);

        assertThat(endedActivities(id)).contains("customerOnboarded");
        stub.verifyThat(2, postRequestedFor(urlEqualTo(UPSERT)));
    }

    @Test
    void aValidationErrorEndsTheProcessThroughTheBpmnError() {
        stub.register(post(urlEqualTo(UPSERT))
                .atPriority(1)
                .willReturn(json(
                        207,
                        "{\"status\":\"COMPLETE\",\"results\":[],\"numErrors\":1,\"errors\":[{\"status\":\"error\","
                                + "\"category\":\"VALIDATION_ERROR\",\"message\":\"Property values were not valid\","
                                + "\"errors\":[{\"message\":\"x\",\"code\":\"INVALID_EMAIL\"}]}]}")));

        String id = submitAndAwaitEnd(ADA);

        assertThat(endedActivities(id))
                .contains("invalidContact", "signUpRejected")
                .doesNotContain("findCompany");
        stub.verifyThat(0, postRequestedFor(urlEqualTo(DEAL_CREATE)));
    }

    @Test
    void aMissingScopeFailsLoudlyWithAnIncidentOnTheFailingTaskOnly() {
        stub.register(post(urlEqualTo(COMPANY_SEARCH))
                .atPriority(1)
                .willReturn(json(
                        403,
                        "{\"status\":\"error\",\"message\":\"This app hasn't been granted all required scopes"
                                + " ada@analytical-engines.example\",\"correlationId\":\"c-2\","
                                + "\"category\":\"MISSING_SCOPES\"}")));

        // every HubSpot task is its own job: the start returns before any HubSpot call
        String id = onboarding.submit(ADA);

        // the job of findCompany is retried by the engine (3 attempts), then it ends with an incident
        Incident incident = await().atMost(Duration.ofSeconds(60))
                .until(
                        () -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .singleResult(),
                        i -> i != null);
        assertThat(incident.getActivityId()).isEqualTo("findCompany");
        assertThat(incident.getIncidentMessage())
                .contains("HTTP 403 (MISSING_SCOPES; correlationId c-2)")
                .doesNotContain("ada@analytical");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .as("the process waits at the incident, it is not rolled back")
                .isEqualTo(1);
        assertThat(endedActivities(id)).contains("upsertContact").doesNotContain("findCompany", "createCompany");
        // the contact was written once (the upsert is not repeated by the retries of the later task),
        // the search was tried three times, and nothing was created
        stub.verifyThat(1, postRequestedFor(urlEqualTo(UPSERT)));
        stub.verifyThat(3, postRequestedFor(urlEqualTo(COMPANY_SEARCH)));
        stub.verifyThat(0, postRequestedFor(urlEqualTo(COMPANY_CREATE)));
        stub.verifyThat(0, postRequestedFor(urlEqualTo(DEAL_CREATE)));
    }

    /** Starts the onboarding and waits until its jobs have run through to the end of the process. */
    private String submitAndAwaitEnd(SignUp signUp) {
        String id = onboarding.submit(signUp);
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(id)
                                .finished()
                                .count())
                        .as("process instance %s has ended", id)
                        .isEqualTo(1));
        return id;
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json;charset=utf-8")
                .withBody(body);
    }

    private static String record(String id, String properties) {
        return "{\"id\":\"" + id + "\",\"properties\":" + properties + ",\"createdAt\":\"2026-01-15T10:00:00.000Z\","
                + "\"updatedAt\":\"2026-01-15T10:00:00.000Z\",\"archived\":false}";
    }

    private static String upsertAnswer(boolean created) {
        return "{\"status\":\"COMPLETE\",\"results\":["
                + record("101", "{\"email\":\"ada@analytical-engines.example\"}")
                        .replace("\"archived\":false}", "\"archived\":false,\"new\":" + created + "}")
                + "]}";
    }

    private Object variable(String processInstanceId, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private List<String> endedActivities(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }
}
