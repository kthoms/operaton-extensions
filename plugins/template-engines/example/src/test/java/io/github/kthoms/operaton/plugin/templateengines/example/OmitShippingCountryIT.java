/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The error path of the example README, as written there: the demo order started without its shipping country. */
@SpringBootTest(properties = "example.omit-shipping-country=true")
@Testcontainers
class OmitShippingCountryIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    TaskService taskService;

    @Test
    void theDemoOrderWithoutAShippingCountryFailsTheCompletionOfTheReviewTask() {
        Task review = taskService
                .createTaskQuery()
                .processInstanceBusinessKey("demo-order-4711")
                .taskDefinitionKey("reviewConfirmation")
                .singleResult();
        assertThat(review).as("the review task of the demo order").isNotNull();

        assertThatThrownBy(() -> taskService.complete(review.getId()))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("velocity template failed: MethodInvocationException")
                .hasStackTraceContaining("Variable $shippingCountry has not been set");
        assertThat(taskService.createTaskQuery().taskId(review.getId()).count())
                .as("the instance stays at the task")
                .isOne();
    }
}
