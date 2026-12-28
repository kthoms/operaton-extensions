/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical;

import static io.github.kthoms.operaton.connector.ical.calendar.Ics.calendar;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.event;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.lines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.ical.calendar.CalendarSource;
import io.github.kthoms.operaton.connector.ical.calendar.Ics;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.connect.ConnectorRequestException;

/** The operations used from BPMN on a real embedded engine: connector and delegate, file variables, failures. */
class ProcessTest {

    static final IcalConnectorPlugin PLUGIN = new IcalConnectorPlugin();
    static WireMockServer server;

    static {
        // the server is started first: the allow-list names its dynamic port
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        PLUGIN.setAllowedHosts("127.0.0.1:" + server.port());
        PLUGIN.setAllowInsecureHttp(true);
        PLUGIN.addCalendarSource(new CalendarSource(
                "team",
                "http://127.0.0.1:" + server.port() + "/dav/team.ics",
                CalendarSource.Auth.BEARER,
                null,
                "s3cr3t-bearer"));
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    private static final String INVITE = Ics.withMethod(
            "REQUEST",
            lines(
                    Ics.BERLIN,
                    event(
                            "kickoff@example.com",
                            "DTSTART;TZID=Europe/Berlin:20260302T100000",
                            "DTEND;TZID=Europe/Berlin:20260302T110000",
                            "SUMMARY:Kick-off",
                            "RRULE:FREQ=WEEKLY;COUNT=2")));

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private static FileValue invite() {
        return Variables.fileValue("invite.ics")
                .file(INVITE.getBytes(StandardCharsets.UTF_8))
                .create();
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void connectorParsesAFileVariableIntoEvents() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("parse-connector", Variables.putValueTyped("invite", invite()));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> events = (List<Map<String, Object>>) variable(instance, "events");
        assertThat(events).hasSize(1);
        assertThat(events.get(0))
                .containsEntry("uid", "kickoff@example.com")
                .containsEntry("summary", "Kick-off")
                .containsEntry("start", "2026-03-02T10:00:00+01:00")
                .containsEntry("recurring", true);
        assertThat(variable(instance, "eventCount")).isEqualTo(1);
        assertThat(variable(instance, "method")).isEqualTo("REQUEST");
    }

    @Test
    @Deployment(resources = "bpmn/expand-connector.bpmn")
    void connectorExpandsTheRecurrenceOfAFileVariable() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("expand-connector", Variables.putValueTyped("invite", invite()));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> occurrences = (List<Map<String, Object>>) variable(instance, "occurrences");
        assertThat(occurrences)
                .extracting(o -> o.get("start"))
                .containsExactly("2026-03-02T10:00:00+01:00", "2026-03-09T10:00:00+01:00");
        assertThat(variable(instance, "occurrenceCount")).isEqualTo(2);
    }

    @Test
    @Deployment(resources = "bpmn/create-delegate.bpmn")
    void delegateCreatesAnInvitationAndStoresItAsAFileVariable() throws IOException {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "create-delegate",
                        Variables.putValue("kickoffStart", "2026-03-02T09:00:00")
                                .putValue("attendees", List.of("al@example.com", "cy@example.com")));

        FileValue invitation = engine.getRuntimeService().getVariableTyped(instance.getId(), "invitation");
        assertThat(invitation.getFilename()).isEqualTo("kickoff.ics");
        assertThat(invitation.getMimeType()).isEqualTo("text/calendar");
        String text;
        try (InputStream in = invitation.getValue()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(text)
                .contains("METHOD:REQUEST")
                .contains("DTSTART;TZID=Europe/Berlin:20260302T090000")
                .contains("DTEND;TZID=Europe/Berlin:20260302T100000")
                .contains("mailto:al@example.com")
                .contains("mailto:cy@example.com");
        assertThat((String) variable(instance, "uid")).endsWith("@operaton");
        assertThat(variable(instance, "invitationMethod")).isEqualTo("REQUEST");
        assertThat(variable(instance, "invitationSize")).isEqualTo((long) text.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    @Deployment(resources = "bpmn/free-busy-delegate.bpmn")
    void delegateCalculatesFreeTimeInWorkingHours() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("free-busy-delegate", Variables.putValueTyped("invite", invite()));

        assertThat(variable(instance, "busyMinutes")).isEqualTo(60L);
        assertThat(variable(instance, "freeMinutes")).isEqualTo(420L);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> free = (List<Map<String, Object>>) variable(instance, "free");
        assertThat(free)
                .extracting(f -> f.get("start") + " " + f.get("end"))
                .containsExactly(
                        "2026-03-02T09:00:00+01:00 2026-03-02T10:00:00+01:00",
                        "2026-03-02T11:00:00+01:00 2026-03-02T17:00:00+01:00");
    }

    @Test
    @Deployment(resources = "bpmn/parse-url-connector.bpmn")
    void connectorParsesACalendarFromAnAllowedUrl() {
        server.stubFor(WireMock.get(WireMock.urlEqualTo("/team.ics"))
                .willReturn(WireMock.aResponse()
                        .withBody(calendar(
                                lines(event("remote", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z"))))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-url-connector",
                        Variables.putValue("calendarUrl", "http://127.0.0.1:" + server.port() + "/team.ics"));

        assertThat(variable(instance, "eventCount")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/fetch-connector.bpmn")
    void connectorDownloadsACalendarIntoAFileVariable() throws IOException {
        String ics = calendar(lines(event("remote", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z")));
        server.stubFor(WireMock.get(WireMock.urlEqualTo("/fetch.ics"))
                .willReturn(WireMock.aResponse().withBody(ics)));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "fetch-connector",
                        Variables.putValue("calendarUrl", "http://127.0.0.1:" + server.port() + "/fetch.ics"));

        FileValue downloaded = engine.getRuntimeService().getVariableTyped(instance.getId(), "downloaded");
        assertThat(downloaded.getFilename()).isEqualTo("team.ics");
        try (InputStream in = downloaded.getValue()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(ics);
        }
        assertThat(variable(instance, "size")).isEqualTo((long) ics.length());
    }

    @Test
    @Deployment(resources = "bpmn/parse-url-connector.bpmn")
    void aDownloadFromAHostThatIsNotAllowedFailsTheTaskWithoutCallingIt() {
        long before = server.getAllServeEvents().size();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-url-connector",
                                Variables.putValue(
                                        "calendarUrl", "http://localhost:" + server.port() + "/x.ics?token=s3cr3t")))
                .isInstanceOf(ConnectorRequestException.class)
                .hasStackTraceContaining("The host 'localhost' is not in allowedHosts")
                .hasMessageNotContaining("s3cr3t");
        assertThat(server.getAllServeEvents()).hasSize((int) before);
    }

    @Test
    @Deployment(resources = "bpmn/source-connector.bpmn")
    void connectorDownloadsFromAConfiguredSourceWithItsCredentialsAndTheUrlStaysOutOfTheProcess() {
        String ics = calendar(lines(event("remote", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z")));
        server.stubFor(WireMock.get(WireMock.urlEqualTo("/dav/team.ics"))
                .withHeader("Authorization", WireMock.equalTo("Bearer s3cr3t-bearer"))
                .willReturn(WireMock.aResponse().withBody(ics)));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("source-connector");

        assertThat(variable(instance, "eventCount")).isEqualTo(1);
        assertThat(engine.getRuntimeService().createVariableInstanceQuery().list())
                .extracting(v -> String.valueOf(v.getValue()))
                .noneMatch(value -> value.contains("s3cr3t-bearer") || value.contains("/dav/team.ics"));
    }

    @Test
    @Deployment(resources = "bpmn/delegate-credential.bpmn")
    void theDelegateFailsForALocalVariableNamedLikeACredential() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("delegate-credential"))
                .hasStackTraceContaining("Unknown parameter 'password' for the ical delegate")
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("hunter2"));
    }

    @Test
    @Deployment(resources = "bpmn/delegate-undeclared.bpmn")
    void theDelegateIgnoresLocalVariablesThatTheTaskDoesNotDeclareEvenWhenTheyAreNamedLikeAParameterOrACredential() {
        // 'status' (not applicable to PARSE) and 'password' are locals of the scope that the task does not declare
        server.stubFor(WireMock.get(WireMock.urlEqualTo("/dav/team.ics"))
                .withHeader("Authorization", WireMock.equalTo("Bearer s3cr3t-bearer"))
                .willReturn(WireMock.aResponse()
                        .withBody(calendar(
                                lines(event("remote", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z"))))));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("delegate-undeclared");

        assertThat(engine.getRuntimeService()
                        .getActivityInstance(instance.getId())
                        .getChildActivityInstances())
                .extracting(a -> a.getActivityId())
                .containsExactly("wait");
    }

    @Test
    @Deployment(resources = "bpmn/bad-parameter-connector.bpmn")
    void anUnknownParameterFailsTheTaskNamingIt() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "bad-parameter-connector", Variables.putValueTyped("invite", invite())))
                .isInstanceOf(ConnectorRequestException.class)
                .hasStackTraceContaining("Unknown parameter 'colour' for the ical connector");
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void aBrokenCalendarFailsTheTaskWithoutQuotingIt() {
        FileValue broken = Variables.fileValue("x.ics")
                .file(
                        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nDTSTART:hunter2\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
                                .getBytes(StandardCharsets.UTF_8))
                .create();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("parse-connector", Variables.putValueTyped("invite", broken)))
                .isInstanceOf(ConnectorRequestException.class)
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("hunter2"));
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void aTimeZoneWithoutADefinitionFailsTheTaskNamingTheEventButNotTheZone() {
        FileValue undefined = Variables.fileValue("x.ics")
                .file(Ics.calendar(
                                lines(event("nozone@example.com", "DTSTART;TZID=Mars/Secret-Olympus:20260302T090000")))
                        .getBytes(StandardCharsets.UTF_8))
                .create();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("parse-connector", Variables.putValueTyped("invite", undefined)))
                .isInstanceOf(ConnectorRequestException.class)
                .hasStackTraceContaining("The DTSTART of the event 'nozone@example.com' names a time zone")
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("Secret-Olympus"));
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void aCalendarThatNestsComponentsTooDeepFailsTheTask() {
        FileValue hostile = Variables.fileValue("x.ics")
                .file(("BEGIN:VCALENDAR\r\n" + "BEGIN:X-A\r\n".repeat(200_000)).getBytes(StandardCharsets.UTF_8))
                .create();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("parse-connector", Variables.putValueTyped("invite", hostile)))
                .isInstanceOf(ConnectorRequestException.class)
                .hasStackTraceContaining("nests components deeper than 64 levels");
    }

    /** The cancel snippet of the README's Usage section, taken from the file as written, runs through {@code ${ical}}. */
    @Test
    void theCancelSnippetOfTheReadmeRunsThroughTheDelegate() throws IOException {
        String readme = java.nio.file.Files.readString(java.nio.file.Path.of("..", "README.md"));
        int from = readme.indexOf("<serviceTask id=\"cancelInvitation\"");
        int to = readme.indexOf("</serviceTask>", from) + "</serviceTask>".length();
        assertThat(from).isPositive();
        String bpmn = """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:operaton="http://operaton.org/schema/1.0/bpmn" targetNamespace="x">
                  <process id="readme-cancel" isExecutable="true" operaton:historyTimeToLive="1">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="cancelInvitation"/>
                    %s
                    <sequenceFlow id="f2" sourceRef="cancelInvitation" targetRef="wait"/>
                    <userTask id="wait"/>
                    <sequenceFlow id="f3" sourceRef="wait" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(readme.substring(from, to));
        String deployment = engine.getRepositoryService()
                .createDeployment()
                .addString("readme-cancel.bpmn", bpmn)
                .deploy()
                .getId();
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "readme-cancel",
                            Variables.putValue("meetingTitle", "Kick-off")
                                    .putValue("slotStart", "2026-03-02T09:00:00")
                                    .putValue("invitationUid", "kickoff-1@example.com")
                                    .putValue("invitationSequence", 0)
                                    .putValue("attendees", List.of("al@example.com")));

            assertThat(variable(instance, "cancelledUid")).isEqualTo("kickoff-1@example.com");
            assertThat(variable(instance, "cancelMethod")).isEqualTo("CANCEL");
            FileValue file = engine.getRuntimeService().getVariableTyped(instance.getId(), "cancellation");
            String text;
            try (InputStream in = file.getValue()) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertThat(text)
                    .contains("METHOD:CANCEL")
                    .contains("STATUS:CANCELLED")
                    .contains("SEQUENCE:1")
                    .contains("SUMMARY:Kick-off");
        } finally {
            engine.getRepositoryService().deleteDeployment(deployment, true);
        }
    }
}
