/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.havingExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.connector.airtable.example.RegistrationService.Registration;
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
 * Runs the event registration end to end against PostgreSQL, with a WireMock container standing in
 * for Airtable. There is no Airtable emulator image, so the stubs follow the Web API reference
 * (list records with filterByFormula, update with performUpsert, update records and the error body)
 * and the test registers them through the container's admin API.
 */
@SpringBootTest
@Testcontainers
class EventRegistrationIT {

    static final String BASE = "appA1b2C3d4E5f6G7";
    static final String SESSIONS = "/v0/" + BASE + "/Sessions";
    static final String ATTENDEES = "/v0/" + BASE + "/Attendees";
    static final String KEYNOTE = "recSESSION0000001";
    static final String ADA_ID = "recATTENDEE000001";
    static final String TOKEN = "it-personal-access-token";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            // the data directory in memory: no anonymous Docker volume is left behind by every test run
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> airtable = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/__admin/health").forStatusCode(200));

    @DynamicPropertySource
    static void airtable(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.airtable.accounts.events.";
        registry.add(prefix + "base-url", () -> "http://" + airtable.getHost() + ":" + airtable.getMappedPort(8080));
        registry.add(prefix + "access-token", () -> TOKEN);
        registry.add(prefix + "base-id", () -> BASE);
        registry.add(prefix + "retry-delay", () -> "PT0.01S");
    }

    @Autowired
    RegistrationService registrations;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    WireMock stub;

    static final Registration ADA =
            new Registration("ada@analytical-engines.example", "Ada Lovelace", "Keynote: The Analytical Engine");

    @BeforeEach
    void stubAirtable() {
        stub = new WireMock(airtable.getHost(), airtable.getMappedPort(8080));
        stub.resetMappings();
        stub.resetRequests();
        stub.register(get(urlPathEqualTo(SESSIONS))
                .willReturn(
                        json(200, records(record(KEYNOTE, "{\"Name\":\"" + ADA.session() + "\",\"Capacity\":120}")))));
        stub.register(patch(urlEqualTo(ATTENDEES))
                .withRequestBody(matchingJsonPath("$.performUpsert"))
                .willReturn(json(200, upsertAnswer(true))));
        stub.register(patch(urlEqualTo(ATTENDEES))
                .withRequestBody(notContaining("performUpsert"))
                .willReturn(json(200, records(record(ADA_ID, "{\"Status\":\"Confirmed\"}")))));
    }

    @Test
    void aRegistrationForAKnownSessionCreatesTheAttendeeAndConfirmsIt() {
        String id = submitAndAwaitEnd(ADA);

        assertThat(endedActivities(id))
                .contains("findSession", "upsertAttendee", "confirmRegistration", "registrationConfirmed")
                .doesNotContain("unknownSession", "registrationRejected");
        assertThat(variable(id, "sessionId")).isEqualTo(KEYNOTE);
        assertThat(variable(id, "attendeeId")).isEqualTo(ADA_ID);
        assertThat(variable(id, "attendeeCreated")).isEqualTo(true);
        stub.verifyThat(
                1,
                getRequestedFor(urlPathEqualTo(SESSIONS))
                        .withHeader("Authorization", equalTo("Bearer " + TOKEN))
                        .withQueryParam("filterByFormula", equalTo("{Name}=\"Keynote: The Analytical Engine\""))
                        .withQueryParam("fields[]", havingExactly("Name", "Capacity"))
                        .withQueryParam("pageSize", equalTo("1")));
        stub.verifyThat(
                1,
                patchRequestedFor(urlEqualTo(ATTENDEES))
                        .withRequestBody(equalToJson("{\"performUpsert\":{\"fieldsToMergeOn\":[\"Email\"]},"
                                + "\"records\":[{\"fields\":{\"Email\":\"ada@analytical-engines.example\","
                                + "\"Name\":\"Ada Lovelace\",\"Session\":[\"" + KEYNOTE
                                + "\"]}}],\"typecast\":false}")));
        stub.verifyThat(
                1,
                patchRequestedFor(urlEqualTo(ATTENDEES))
                        .withRequestBody(equalToJson("{\"records\":[{\"id\":\"" + ADA_ID + "\","
                                + "\"fields\":{\"Status\":\"Confirmed\"}}],\"typecast\":false}")));
    }

    @Test
    void anUnknownSessionEndsWithoutWritingAnAttendee() {
        stub.register(get(urlPathEqualTo(SESSIONS)).atPriority(1).willReturn(json(200, "{\"records\":[]}")));

        String id = submitAndAwaitEnd(new Registration("ada@analytical-engines.example", "Ada Lovelace", "Nope"));

        assertThat(endedActivities(id)).contains("unknownSession").doesNotContain("upsertAttendee");
        stub.verifyThat(0, patchRequestedFor(urlEqualTo(ATTENDEES)));
    }

    @Test
    void aRegistrationSubmittedTwiceUpdatesTheSameAttendee() {
        stub.register(patch(urlEqualTo(ATTENDEES))
                .atPriority(1)
                .withRequestBody(matchingJsonPath("$.performUpsert"))
                .inScenario("register")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, upsertAnswer(true)))
                .willSetStateTo("known"));
        stub.register(patch(urlEqualTo(ATTENDEES))
                .atPriority(1)
                .withRequestBody(matchingJsonPath("$.performUpsert"))
                .inScenario("register")
                .whenScenarioStateIs("known")
                .willReturn(json(200, upsertAnswer(false))));

        String first = submitAndAwaitEnd(ADA);
        String second = submitAndAwaitEnd(ADA);

        assertThat(variable(first, "attendeeCreated")).isEqualTo(true);
        assertThat(variable(second, "attendeeCreated")).isEqualTo(false);
        assertThat(variable(second, "attendeeId")).isEqualTo(variable(first, "attendeeId"));
        // the attendee is only ever written by the upsert, never by a plain create
        stub.verifyThat(
                2, patchRequestedFor(urlEqualTo(ATTENDEES)).withRequestBody(matchingJsonPath("$.performUpsert")));
    }

    @Test
    void aRateLimitedUpsertWaitsAndGoesOn() {
        stub.register(patch(urlEqualTo(ATTENDEES))
                .atPriority(1)
                .withRequestBody(matchingJsonPath("$.performUpsert"))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(
                                429,
                                "{\"error\":{\"type\":\"RATE_LIMIT_REACHED\",\"message\":\"Rate limit exceeded."
                                        + " Please try again later\"}}")
                        .withHeader("Retry-After", "1"))
                .willSetStateTo("open"));

        String id = submitAndAwaitEnd(ADA);

        assertThat(endedActivities(id)).contains("registrationConfirmed");
        stub.verifyThat(
                2, patchRequestedFor(urlEqualTo(ATTENDEES)).withRequestBody(matchingJsonPath("$.performUpsert")));
    }

    @Test
    void anInvalidValueEndsTheProcessThroughTheBpmnError() {
        stub.register(patch(urlEqualTo(ATTENDEES))
                .atPriority(1)
                .withRequestBody(matchingJsonPath("$.performUpsert"))
                .willReturn(json(
                        422,
                        "{\"error\":{\"type\":\"INVALID_VALUE_FOR_COLUMN\",\"message\":\"Field \\\"Email\\\" cannot"
                                + " accept the provided value\"}}")));

        String id = submitAndAwaitEnd(ADA);

        assertThat(endedActivities(id))
                .contains("invalidRegistration", "registrationRejected")
                .doesNotContain("confirmRegistration");
        stub.verifyThat(0, patchRequestedFor(urlEqualTo(ATTENDEES)).withRequestBody(notContaining("performUpsert")));
    }

    @Test
    void aTokenWithoutAccessFailsLoudlyWithAnIncidentOnTheFailingTaskOnly() {
        stub.register(
                get(urlPathEqualTo(SESSIONS))
                        .atPriority(1)
                        .willReturn(
                                json(
                                        403,
                                        "{\"error\":{\"type\":\"INVALID_PERMISSIONS_OR_MODEL_NOT_FOUND\",\"message\":\"Invalid"
                                                + " permissions, or the requested model was not found. ada@analytical-engines.example\"}}")));

        // every Airtable task is its own job: the start returns before any Airtable call
        String id = registrations.submit(ADA);

        // the job of findSession is retried by the engine (3 attempts), then it ends with an incident
        Incident incident = await().atMost(Duration.ofSeconds(60))
                .until(
                        () -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .singleResult(),
                        i -> i != null);
        assertThat(incident.getActivityId()).isEqualTo("findSession");
        assertThat(incident.getIncidentMessage())
                .contains("HTTP 403 (INVALID_PERMISSIONS_OR_MODEL_NOT_FOUND)")
                .doesNotContain("ada@analytical")
                .doesNotContain(TOKEN);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .as("the process waits at the incident, it is not rolled back")
                .isEqualTo(1);
        stub.verifyThat(3, getRequestedFor(urlPathEqualTo(SESSIONS)));
        stub.verifyThat(0, patchRequestedFor(urlEqualTo(ATTENDEES)));
    }

    /** Starts the registration and waits until its jobs have run through to the end of the process. */
    private String submitAndAwaitEnd(Registration registration) {
        String id = registrations.submit(registration);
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
                .withHeader("Content-Type", "application/json; charset=utf-8")
                .withBody(body);
    }

    private static String record(String id, String fields) {
        return "{\"id\":\"" + id + "\",\"createdTime\":\"2026-01-15T10:00:00.000Z\",\"fields\":" + fields + "}";
    }

    private static String records(String... recordJson) {
        return "{\"records\":[" + String.join(",", recordJson) + "]}";
    }

    private static String upsertAnswer(boolean created) {
        String ids = "[\"" + ADA_ID + "\"]";
        return "{\"createdRecords\":" + (created ? ids : "[]") + ",\"updatedRecords\":" + (created ? "[]" : ids)
                + ",\"records\":[" + record(ADA_ID, "{\"Email\":\"ada@analytical-engines.example\"}") + "]}";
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
