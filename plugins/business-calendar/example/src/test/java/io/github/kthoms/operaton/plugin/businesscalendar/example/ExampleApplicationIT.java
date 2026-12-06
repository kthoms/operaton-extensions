/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the support ticket process end to end against PostgreSQL with the clock fixed to Friday 2026-03-06, 16:00 in
 * Berlin: the support desk works Monday to Friday, 08:00-12:00 and 13:00-17:00.
 */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    ManagementService managementService;

    @Autowired
    HistoryService historyService;

    @Autowired
    RepositoryService repositoryService;

    @BeforeEach
    void fixTheClockToFridayAfternoon() {
        setClock("2026-03-06T16:00");
    }

    @AfterEach
    void releaseTheClockAndTheInstances() {
        ClockUtil.reset();
        runtimeService
                .createProcessInstanceQuery()
                .processDefinitionKey("support-ticket")
                .list()
                .forEach(i -> runtimeService.deleteProcessInstance(i.getId(), "test cleanup"));
    }

    private static void setClock(String berlinLocalDateTime) {
        ClockUtil.setCurrentTime(Date.from(
                LocalDateTime.parse(berlinLocalDateTime).atZone(BERLIN).toInstant()));
    }

    private static String berlin(Date date) {
        return date.toInstant().atZone(BERLIN).toLocalDateTime().toString();
    }

    private Task task(String instanceId, String definitionKey) {
        return taskService
                .createTaskQuery()
                .processInstanceId(instanceId)
                .taskDefinitionKey(definitionKey)
                .singleResult();
    }

    @Test
    void ticketIsResolvedWithinItsWorkingTimeDueDate() {
        String instanceId = runtimeService
                .startProcessInstanceByKey("support-ticket", "ticket-1")
                .getId();

        Task handle = task(instanceId, "handleTicket");
        // PT8H from Friday 16:00: 1h on Friday, then Monday 08:00-12:00 (4h) and 13:00-16:00 (3h)
        assertThat(berlin(handle.getDueDate())).isEqualTo("2026-03-09T16:00");
        Job escalation =
                managementService.createJobQuery().processInstanceId(instanceId).singleResult();
        // @support:P2D: the second following working day, Tuesday, at the same time of day
        assertThat(berlin(escalation.getDuedate())).isEqualTo("2026-03-10T16:00");

        taskService.complete(handle.getId());

        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instanceId)
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(managementService
                        .createJobQuery()
                        .processInstanceId(instanceId)
                        .count())
                .as("the escalation timer is gone with the task")
                .isZero();
    }

    @Test
    void unresolvedTicketEscalatesAfterTwoWorkingDays() {
        String instanceId = runtimeService
                .startProcessInstanceByKey("support-ticket", "ticket-2")
                .getId();

        setClock("2026-03-10T15:59");
        await().during(java.time.Duration.ofSeconds(3))
                .untilAsserted(() -> assertThat(task(instanceId, "reviewEscalatedTicket"))
                        .as("not yet due at 15:59 on Tuesday")
                        .isNull());

        setClock("2026-03-10T16:00");
        await().atMost(java.time.Duration.ofSeconds(30))
                .untilAsserted(() ->
                        assertThat(task(instanceId, "reviewEscalatedTicket")).isNotNull());

        Task review = task(instanceId, "reviewEscalatedTicket");
        // PT2H from Tuesday 16:00: 1h on Tuesday, 1h on Wednesday 08:00
        assertThat(berlin(review.getDueDate())).isEqualTo("2026-03-11T09:00");
        assertThat(task(instanceId, "handleTicket")).as("interrupted").isNull();
    }

    @Test
    void aModelWithAnUnknownCalendarIsRefused() {
        assertThatThrownBy(() -> repositoryService
                        .createDeployment()
                        .addModelInstance(
                                "broken.bpmn",
                                Bpmn.createExecutableProcess("broken-ticket")
                                        .operatonHistoryTimeToLive(1)
                                        .startEvent()
                                        .timerWithDuration("@suport:PT1H")
                                        .endEvent()
                                        .done())
                        .deploy())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("unknown business calendar 'suport'")
                .hasMessageContaining("support");
    }
}
