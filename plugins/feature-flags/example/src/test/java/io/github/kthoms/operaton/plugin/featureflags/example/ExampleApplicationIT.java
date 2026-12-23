/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the order pricing process end to end against PostgreSQL: the flag routes by the customer's country. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    IdentityService identityService;

    private Task start(String businessKey, String country) {
        String id = runtimeService
                .startProcessInstanceByKey("order-pricing", businessKey, Variables.putValue("country", country))
                .getId();
        return taskService.createTaskQuery().processInstanceId(id).singleResult();
    }

    private void finish(Task task) {
        taskService.complete(task.getId());
        await().untilAsserted(() -> assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(task.getProcessInstanceId())
                        .finished()
                        .count())
                .isEqualTo(1));
    }

    @Test
    void theAssigneesOfTheProcessExistAsDemoUsers() {
        assertThat(identityService.createUserQuery().userId("alice").count()).isEqualTo(1);
        assertThat(identityService.createUserQuery().userId("bob").count()).isEqualTo(1);
    }

    @Test
    void customersInGermanyGetTheNewPricing() {
        Task task = start("order-1", "DE");

        assertThat(task.getTaskDefinitionKey()).isEqualTo("priceWithNewModel");
        assertThat(task.getAssignee()).isEqualTo("alice");
        finish(task);
    }

    @Test
    void otherCustomersKeepTheLegacyPricing() {
        Task task = start("order-2", "US");

        assertThat(task.getTaskDefinitionKey()).isEqualTo("priceWithLegacyModel");
        assertThat(task.getAssignee()).isEqualTo("bob");
        finish(task);
    }

    @Test
    void anOrderWithoutCountryTakesTheLegacyPath() {
        String id = runtimeService
                .startProcessInstanceByKey("order-pricing", "order-3")
                .getId();
        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();

        assertThat(task.getTaskDefinitionKey()).isEqualTo("priceWithLegacyModel");
        finish(task);
    }

    /** A country the plugin cannot pass to the provider fails the start loudly and leaves no instance behind. */
    @Test
    void aCountryOfAnUnsupportedTypeFailsTheStartAndLeavesNoInstance() {
        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey(
                        "order-pricing",
                        "order-4",
                        Variables.createVariables()
                                .putValueTyped("country", Variables.untypedValue(new StringBuilder("DE"), true))))
                .isInstanceOf(ProcessEngineException.class)
                .hasStackTraceContaining("process variable 'country'");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("order-4")
                        .count())
                .isZero();
    }
}
