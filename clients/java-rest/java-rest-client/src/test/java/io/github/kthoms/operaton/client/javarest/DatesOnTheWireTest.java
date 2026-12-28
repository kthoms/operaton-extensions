/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.client.javarest.api.DeploymentApi;
import io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.TaskApi;
import io.github.kthoms.operaton.client.javarest.model.TaskDto;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Every date in a body, a query parameter and a form field leaves the client in the engine's one form (CLI-11). */
class DatesOnTheWireTest {

    private static StubServer stub;

    @BeforeAll
    static void start() {
        stub = new StubServer();
    }

    @AfterAll
    static void stop() {
        stub.close();
    }

    @BeforeEach
    void reset() {
        stub.requests.clear();
        stub.answering(StubServer.Response.json(200, "[]"));
    }

    record Case(String name, OffsetDateTime value, String wire) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Case> cases() {
        return Stream.of(
                new Case("UTC", OffsetDateTime.parse("2030-01-23T11:42:42Z"), "2030-01-23T11:42:42.000+0000"),
                new Case("+05:30", OffsetDateTime.parse("2030-01-23T13:42:42+05:30"), "2030-01-23T13:42:42.000+0530"),
                new Case(
                        "negative offset",
                        OffsetDateTime.parse("2030-01-23T13:42:42-03:30"),
                        "2030-01-23T13:42:42.000-0330"),
                new Case(
                        "microseconds",
                        OffsetDateTime.parse("2030-01-23T13:42:42.123456+02:00"),
                        "2030-01-23T13:42:42.123+0200"),
                new Case(
                        "zero milliseconds",
                        OffsetDateTime.parse("2030-01-23T13:42:00+02:00"),
                        "2030-01-23T13:42:00.000+0200"),
                new Case(
                        "before 1970",
                        OffsetDateTime.parse("1969-12-31T23:59:59.999999Z"),
                        "1969-12-31T23:59:59.999+0000"),
                new Case(
                        "far before 1970",
                        Instant.parse("1850-03-04T05:06:07.5Z").atOffset(ZoneOffset.ofHours(-8)),
                        "1850-03-03T21:06:07.500-0800"));
    }

    @ParameterizedTest
    @MethodSource("cases")
    void inTheBody(Case c) throws Exception {
        stub.answering(StubServer.Response.noContent());
        new TaskApi(stub.apiClient())
                .updateTask("t1", new TaskDto().due(c.value()).followUp(c.value()));

        JsonNode body = new ObjectMapper().readTree(stub.last().body());
        assertThat(body.get("due").asText()).isEqualTo(c.wire());
        assertThat(body.get("followUp").asText()).isEqualTo(c.wire());
    }

    @ParameterizedTest
    @MethodSource("cases")
    void inTheQuery(Case c) throws Exception {
        new HistoricProcessInstanceApi(stub.apiClient())
                .getHistoricProcessInstanceDurationReport(
                        HistoricProcessInstanceApi.APIGetHistoricProcessInstanceDurationReportRequest.newBuilder()
                                .reportType("duration")
                                .periodUnit("month")
                                .startedAfter(c.value())
                                .build());

        String query = stub.last().rawQuery();
        Matcher matcher = Pattern.compile("startedAfter=([^&]+)").matcher(query);
        assertThat(matcher.find()).as(query).isTrue();
        assertThat(java.net.URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8))
                .isEqualTo(c.wire());
    }

    @ParameterizedTest
    @MethodSource("cases")
    void inAFormField(Case c) throws Exception {
        stub.answering(StubServer.Response.json(200, "{}"));
        new DeploymentApi(stub.apiClient())
                .createDeployment(DeploymentApi.APICreateDeploymentRequest.newBuilder()
                        .deploymentActivationTime(c.value())
                        .data(BinaryContent.of("a.bpmn", "<x/>".getBytes(StandardCharsets.UTF_8)))
                        .build());

        String form = stub.last().bodyText();
        Matcher matcher = Pattern.compile("name=\"deployment-activation-time\"\r\n\r\n([^\r]*)\r\n")
                .matcher(form);
        assertThat(matcher.find()).as(form).isTrue();
        assertThat(matcher.group(1)).isEqualTo(c.wire());
    }

    @Test
    void theStringDateFiltersOfGetTaskTakeTheFormatterOutput() throws Exception {
        OffsetDateTime due = OffsetDateTime.parse("2030-01-23T13:42:42.123456+05:30");
        new TaskApi(stub.apiClient())
                .getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                        .dueAfter(OperatonDates.format(due))
                        .createdOn(OperatonDates.format(due))
                        .build());

        String query = java.net.URLDecoder.decode(stub.last().rawQuery(), StandardCharsets.UTF_8);
        assertThat(List.of(query.split("&")))
                .contains("dueAfter=2030-01-23T13:42:42.123+0530", "createdOn=2030-01-23T13:42:42.123+0530");
    }

    @Test
    void datesInAnswersAreReadInEveryForm() throws Exception {
        stub.answering(StubServer.Response.json(
                200,
                "{\"id\":\"t1\",\"created\":\"2030-01-23T13:42:42.000+0200\",\"due\":\"2030-01-23T11:42:42.000Z\","
                        + "\"followUp\":\"2030-01-23T13:42:42.123456789+02:00\"}"));
        var task = new TaskApi(stub.apiClient()).getTask("t1");

        assertThat(task.getCreated().toInstant()).isEqualTo(Instant.parse("2030-01-23T11:42:42Z"));
        assertThat(task.getDue().toInstant()).isEqualTo(Instant.parse("2030-01-23T11:42:42Z"));
        assertThat(task.getFollowUp().toInstant()).isEqualTo(Instant.parse("2030-01-23T11:42:42.123456789Z"));
    }
}
