/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.example;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.connect.ConnectorRequestException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the meeting scheduling process end to end: PostgreSQL for the engine, the team calendar (a server of its own in
 * production) played by WireMock with the same mappings as the example's compose.yaml, and the connector downloading
 * it through the allow-list.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext
class MeetingSchedulingIT {

    // The same mappings the example's compose.yaml serves (wiremock/mappings, wiremock/__files)
    private static final WireMockServer CALENDAR =
            new WireMockServer(WireMockConfiguration.options().dynamicPort().usingFilesUnderDirectory("wiremock"));

    static {
        CALENDAR.start();
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @DynamicPropertySource
    static void ical(DynamicPropertyRegistry registry) {
        // the WireMock server is plain HTTP on loopback with a dynamic port: the only place that switches HTTP on
        registry.add("operaton.extensions.connector.ical.allowed-hosts", () -> "127.0.0.1:" + CALENDAR.port());
        registry.add("operaton.extensions.connector.ical.allow-insecure-http", () -> "true");
    }

    @AfterAll
    static void stopCalendar() {
        CALENDAR.stop();
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void resetRequests() {
        CALENDAR.resetRequests();
    }

    @AfterEach
    void removeRunningInstances() {
        runtimeService
                .createProcessInstanceQuery()
                .list()
                .forEach(i -> runtimeService.deleteProcessInstance(i.getId(), "test cleanup"));
    }

    private static String calendarUrl() {
        return "http://127.0.0.1:" + CALENDAR.port() + "/calendars/team.ics";
    }

    private ProcessInstance request(String day, String nextDay, String url) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("calendarUrl", url);
        variables.put("windowStart", day);
        variables.put("windowEnd", nextDay);
        variables.put("timeZone", "Europe/Berlin");
        variables.put("meetingTitle", "Architecture review");
        variables.put("organizer", "alice@example.test");
        variables.put("attendees", "bob@example.test, carol@example.test");
        return runtimeService.startProcessInstanceByKey("meeting-scheduling", variables);
    }

    @Test
    void theFirstFreeHourOfTheWorkdayIsOfferedInAnInvitation() throws IOException {
        // Monday 2026-03-02: stand-up 09:30-09:45 (a daily rule), sprint planning 10:00-12:00, focus time
        // 13:00-15:00 that is marked as free. One hour or more is free from 12:00 on.
        ProcessInstance instance = request("2026-03-02", "2026-03-03", calendarUrl());

        CALENDAR.verify(1, getRequestedFor(urlPathEqualTo("/calendars/team.ics")));
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("Send the invitation to the attendees");
        assertThat(runtimeService.getVariable(instance.getId(), "slotStart")).isEqualTo("2026-03-02T12:00:00+01:00");
        // 15 minutes stand-up + 2 hours planning
        assertThat(runtimeService.getVariable(instance.getId(), "busyMinutes")).isEqualTo(135L);
        FileValue invitation = runtimeService.getVariableTyped(instance.getId(), "invitation");
        assertThat(invitation.getFilename()).isEqualTo("invitation.ics");
        assertThat(invitation.getMimeType()).isEqualTo("text/calendar");
        String text;
        try (InputStream in = invitation.getValue()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(text)
                .contains("METHOD:REQUEST")
                .contains("SUMMARY:Architecture review")
                .contains("DTSTART;TZID=Europe/Berlin:20260302T120000")
                .contains("DTEND;TZID=Europe/Berlin:20260302T130000")
                .contains("mailto:alice@example.test")
                .contains("mailto:bob@example.test")
                .contains("mailto:carol@example.test")
                .contains("UID:" + runtimeService.getVariable(instance.getId(), "invitationUid"));

        // the person sends the invitation and completes the task: the process ends in "Invitation sent"
        taskService.complete(taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId());
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("endSent")
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    void aDayThatIsBookedSolidEndsWithoutASlot() {
        // Tuesday 2026-03-03: the team offsite takes 09:00-17:00
        ProcessInstance instance = request("2026-03-03", "2026-03-04", calendarUrl());

        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("endNoSlot")
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("freeSlotCount")
                        .singleResult()
                        .getValue())
                .isEqualTo(0);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("invitation")
                        .count())
                .isZero();
    }

    @Test
    void aCalendarOnAHostThatIsNotAllowedIsNeverCalled() {
        String elsewhere = "http://localhost:" + CALENDAR.port() + "/calendars/team.ics?token=do-not-log-me";

        assertThatThrownBy(() -> request("2026-03-02", "2026-03-03", elsewhere))
                .isInstanceOf(ConnectorRequestException.class)
                .hasStackTraceContaining("The host 'localhost' is not in allowedHosts")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("do-not-log-me"));
        CALENDAR.verify(0, getRequestedFor(urlPathEqualTo("/calendars/team.ics")));
    }
}
