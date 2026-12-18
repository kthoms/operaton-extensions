/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the order confirmation process end to end against PostgreSQL: Mustache renders the text confirmation, Thymeleaf
 * the HTML mail when the review task starts, Velocity the packing slip when it completes.
 */
@SpringBootTest(properties = "example.start-demo-order=false")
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

    private ProcessInstance startOrder(Map<String, Object> variables) {
        return runtimeService.startProcessInstanceByKey("order-confirmation", variables);
    }

    private Task reviewTask(ProcessInstance instance) {
        return taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey("reviewConfirmation")
                .singleResult();
    }

    @Test
    void rendersTextHtmlAndPackingSlipAndEndsTheProcess() {
        ProcessInstance instance = startOrder(DemoOrderStarter.orderVariables("Anne O'Brien & Sons"));

        assertThat(runtimeService.getVariable(instance.getId(), "confirmationText"))
                .isEqualTo("""
                        Dear Anne O'Brien & Sons,

                        thank you for your order 4711.

                        1 x Mechanical keyboard  89.90 EUR
                        2 x Wireless mouse  24.50 EUR

                        Total: 138.90 EUR
                        """);

        Task review = reviewTask(instance);
        assertThat(runtimeService.getVariableLocal(review.getExecutionId(), "confirmationHtml"))
                .isEqualTo("""
                        <html>
                        <body>
                        <p>Dear <span>Anne O&#39;Brien &amp; Sons</span>,</p>
                        <p>Thank you for your order <b>4711</b>.</p>
                        <table>
                        <tr><td>1</td><td>Mechanical keyboard</td><td>89.90</td></tr>
                        <tr><td>2</td><td>Wireless mouse</td><td>24.50</td></tr>
                        </table>
                        <p>Total: <span>138.90</span> EUR</p>
                        </body>
                        </html>
                        """);

        taskService.complete(review.getId());

        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("packingSlip")
                        .singleResult()
                        .getValue())
                .isEqualTo(
                        "PACKING SLIP 4711\nShip to: Anne O'Brien & Sons (Germany)\n1 x Mechanical keyboard\n2 x Wireless mouse\n");
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aMissingVariableFailsTheVelocityPackingSlipAndTheTaskStaysOpenUntilItIsSet() {
        Map<String, Object> variables = DemoOrderStarter.orderVariables("Anne Smith");
        variables.remove("shippingCountry");
        ProcessInstance instance = startOrder(variables);
        Task review = reviewTask(instance);

        assertThatThrownBy(() -> taskService.complete(review.getId()))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("velocity template failed")
                .hasStackTraceContaining("Variable $shippingCountry has not been set");
        assertThat(reviewTask(instance))
                .as("the failed completion is rolled back")
                .isNotNull();

        runtimeService.setVariable(instance.getId(), "shippingCountry", "Austria");
        taskService.complete(review.getId());

        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("packingSlip")
                        .singleResult()
                        .getValue())
                .isEqualTo(
                        "PACKING SLIP 4711\nShip to: Anne Smith (Austria)\n1 x Mechanical keyboard\n2 x Wireless mouse\n");
    }
}
