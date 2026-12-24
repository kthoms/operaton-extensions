/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The Operaton Spring Boot engine picks up the plugin the starter configures: the {@code ical} connector (found
 * through the connect plugin) and the {@code ${ical}} delegate bean (resolved from the Spring context) run in it.
 * {@code starter-parse.bpmn} and {@code starter-create.bpmn} in {@code src/test/resources/processes} are deployed by
 * the engine's auto-deployment.
 */
@SpringBootTest(
        classes = StarterEngineTest.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:ical-starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.bpm.generic-properties.properties.historyTimeToLive=P1D"
        })
class StarterEngineTest {

    @SpringBootApplication
    static class App {}

    @Autowired
    RuntimeService runtimeService;

    private static final String INVITE = String.join(
            "\r\n",
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Test//Test//EN",
            "METHOD:REQUEST",
            "BEGIN:VEVENT",
            "UID:kickoff@example.com",
            "DTSTAMP:20260101T000000Z",
            "DTSTART:20260302T090000Z",
            "DTEND:20260302T100000Z",
            "SUMMARY:Kick-off",
            "END:VEVENT",
            "END:VCALENDAR",
            "");

    @Test
    void theConnectorRunsInTheSpringBootEngine() {
        FileValue invite = Variables.fileValue("invite.ics")
                .file(INVITE.getBytes(StandardCharsets.UTF_8))
                .create();

        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("starter-parse", Variables.putValueTyped("invite", invite));

        assertThat(runtimeService.getVariable(instance.getId(), "eventCount")).isEqualTo(1);
        assertThat(runtimeService.getVariable(instance.getId(), "method")).isEqualTo("REQUEST");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> events =
                (List<Map<String, Object>>) runtimeService.getVariable(instance.getId(), "events");
        assertThat(events).hasSize(1);
        assertThat(events.get(0))
                .containsEntry("uid", "kickoff@example.com")
                .containsEntry("summary", "Kick-off")
                .containsEntry("start", "2026-03-02T10:00:00+01:00");
    }

    @Test
    void theDelegateBeanOfTheSpringContextRunsInTheSpringBootEngine() throws Exception {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "starter-create",
                Variables.putValue("kickoffStart", "2026-03-02T09:00:00")
                        .putValue("attendees", List.of("al@example.com")));

        FileValue invitation = runtimeService.getVariableTyped(instance.getId(), "invitation");
        String text;
        try (InputStream in = invitation.getValue()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(invitation.getFilename()).isEqualTo("kickoff.ics");
        assertThat(text)
                .contains("METHOD:REQUEST")
                .contains("DTSTART;TZID=Europe/Berlin:20260302T090000")
                .contains("mailto:al@example.com");
        assertThat(runtimeService.getVariable(instance.getId(), "invitationMethod"))
                .isEqualTo("REQUEST");
    }
}
