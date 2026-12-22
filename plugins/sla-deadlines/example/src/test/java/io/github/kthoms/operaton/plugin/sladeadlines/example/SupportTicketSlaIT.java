/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs support tickets end to end on PostgreSQL with the job executor of the application: a ticket that is handled in
 * time ends without a breach job left behind; a ticket whose first response is late is escalated, counted on
 * {@code /actuator/prometheus} and keeps its resolution SLA. The clock is moved instead of waiting four hours.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            // @SpringBootTest switches metrics export off by default
            "management.prometheus.metrics.export.enabled=true"
        })
@Testcontainers
class SupportTicketSlaIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Value("${local.server.port}")
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    ManagementService managementService;

    @Autowired
    HistoryService historyService;

    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void resetClock() {
        ClockUtil.reset();
    }

    @Test
    void aTicketHandledInTimeEndsAndLeavesNoBreachJob() throws Exception {
        String id = runtimeService
                .startProcessInstanceByKey("support-ticket", "T-1001")
                .getId();
        assertThat(jobDueDates(id)).hasSize(2);

        taskService.complete(task(id, "triageTicket").getId());
        assertThat(jobDueDates(id))
                .as("the first-response SLA ended with the task")
                .hasSize(1);
        taskService.complete(task(id, "resolveTicket").getId());

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .isZero();
        assertThat(managementService
                        .createJobQuery()
                        .processDefinitionKey("support-ticket")
                        .count())
                .isZero();
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(id)
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aLateFirstResponseEscalatesTheTicketAndIsCountedButTheResolutionSlaStays() throws Exception {
        Instant start = Instant.now();
        String id = runtimeService
                .startProcessInstanceByKey("support-ticket", "T-1002")
                .getId();
        List<Instant> dueDates = jobDueDates(id);
        assertThat(dueDates).hasSize(2);
        assertThat(Duration.between(start, dueDates.get(0)))
                .isBetween(
                        Duration.ofHours(4).minusMinutes(1), Duration.ofHours(4).plusMinutes(1));
        assertThat(Duration.between(start, dueDates.get(1)))
                .isBetween(
                        Duration.ofHours(24).minusMinutes(1),
                        Duration.ofHours(24).plusMinutes(1));

        ClockUtil.setCurrentTime(Date.from(start.plus(Duration.ofHours(5))));

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(runtimeService.getVariable(id, FirstResponseEscalation.VARIABLE))
                    .isEqualTo(true);
            assertThat(task(id, "triageTicket").getPriority()).isEqualTo(FirstResponseEscalation.ESCALATED_PRIORITY);
            assertThat(metric(scrape(), "operaton_sla_breaches_total", "sla=\"first-response\""))
                    .hasValue(1);
        });
        assertThat(jobDueDates(id)).as("the resolution SLA is still armed").hasSize(1);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .as("a breach does not stop the ticket")
                .isEqualTo(1);
        String body = scrape();
        assertThat(metric(
                        body,
                        "operaton_sla_breaches_total",
                        "scope=\"TASK\"",
                        "process_definition_key=\"support-ticket\""))
                .hasValue(1);

        taskService.complete(task(id, "triageTicket").getId());
        taskService.complete(task(id, "resolveTicket").getId());
        assertThat(managementService
                        .createJobQuery()
                        .processDefinitionKey("support-ticket")
                        .count())
                .isZero();
    }

    @Test
    void aTicketThatIsNotResolvedInADayBreachesItsResolutionSla() throws Exception {
        Instant start = Instant.now();
        String id = runtimeService
                .startProcessInstanceByKey("support-ticket", "T-1003")
                .getId();
        taskService.complete(task(id, "triageTicket").getId());

        ClockUtil.setCurrentTime(Date.from(start.plus(Duration.ofHours(25))));

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(metric(scrape(), "operaton_sla_breaches_total", "sla=\"resolution\"", "scope=\"PROCESS\""))
                    .hasValue(1);
        });
        assertThat(managementService
                        .createJobQuery()
                        .processDefinitionKey("support-ticket")
                        .count())
                .isZero();
        assertThat(runtimeService.getVariable(id, FirstResponseEscalation.VARIABLE))
                .as("the first response was in time")
                .isNull();
        taskService.complete(task(id, "resolveTicket").getId());
    }

    private Task task(String processInstanceId, String definitionKey) {
        return taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey(definitionKey)
                .singleResult();
    }

    /**
     * Due dates of the breach jobs of an instance: the timer of the task SLA carries the instance id, the job of the
     * process SLA carries it only in its configuration.
     */
    private List<Instant> jobDueDates(String processInstanceId) {
        return managementService.createJobQuery().orderByJobDuedate().asc().list().stream()
                .filter(job -> processInstanceId.equals(job.getProcessInstanceId())
                        || (job instanceof JobEntity entity
                                && "sla-breach".equals(entity.getJobHandlerType())
                                && entity.getJobHandlerConfigurationRaw().contains("|" + processInstanceId + "|")))
                .map(Job::getDuedate)
                .map(Date::toInstant)
                .toList();
    }

    private String scrape() throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response.body();
    }

    /** Value of the first sample of the given metric whose label set contains all the given labels. */
    private static OptionalDouble metric(String body, String name, String... labels) {
        Pattern sample = Pattern.compile("^" + Pattern.quote(name) + "(\\{[^}]*})? (\\S+)$");
        return Stream.of(body.split("\n"))
                .map(sample::matcher)
                .filter(m -> m.matches()
                        && Stream.of(labels)
                                .allMatch(l -> m.group(1) != null && m.group(1).contains(l)))
                .mapToDouble(m -> Double.parseDouble(m.group(2)))
                .findFirst();
    }
}
