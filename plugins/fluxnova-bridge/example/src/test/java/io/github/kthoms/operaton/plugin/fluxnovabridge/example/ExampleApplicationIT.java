/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.example;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.finos.fluxnova.ai.mcp.server.registry.ToolConfig;
import org.finos.fluxnova.ai.mcp.server.registry.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the fixture process end to end, exercising every SPI kind the spec requires (Review Focus 6): the process is
 * started through the registered AI/MCP tool (engine plugin + parse listener), runs a Fluxnova-typed delegate, an
 * {@code ExecutionListener} and a {@code TaskListener}, calls a Fluxnova connector through the bridge's connector
 * provider adapter, and round-trips a Spin {@code json} value — then confirms the user task so the process
 * completes.
 */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    ToolRegistry toolRegistry;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Test
    void theFixtureProcessExercisesEverySpiKind() throws Exception {
        assertThat(toolRegistry.isRegistered("greet")).isTrue();
        ToolConfig tool = toolRegistry.getToolConfig("greet");

        Object result = tool.handler().execute(Map.of("name", "Ada"));
        assertThat(result).isNotNull();

        Task confirmation =
                taskService.createTaskQuery().taskDefinitionKey("confirm").singleResult();
        assertThat(confirmation)
                .as("the process reached the confirmation user task")
                .isNotNull();
        assertThat(variable(confirmation.getProcessInstanceId(), "taskListenerFired"))
                .as("the Fluxnova-typed TaskListener recorded its invocation")
                .isEqualTo(Boolean.TRUE);

        taskService.complete(confirmation.getId());

        String processInstanceId = confirmation.getProcessInstanceId();
        HistoricProcessInstance instance = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        assertThat(instance.getEndTime()).as("the process completed").isNotNull();

        assertThat(variable(processInstanceId, "greeting")).isEqualTo("Hello Ada");
        assertThat(variable(processInstanceId, "executionListenerFired"))
                .as("the Fluxnova-typed ExecutionListener recorded its invocation")
                .isEqualTo(Boolean.TRUE);
        assertThat(variable(processInstanceId, "connectorAnswer"))
                .as("the Fluxnova connector, reached through the bridge's connector provider adapter")
                .isEqualTo("echo:Ada");
        assertThat(variable(processInstanceId, "documentName"))
                .as("the Spin json value round-tripped through the bridge unchanged")
                .isEqualTo("Ada");
    }

    private Object variable(String processInstanceId, String name) {
        HistoricVariableInstance variable = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult();
        assertThat(variable).as("historic variable '%s'", name).isNotNull();
        return variable.getValue();
    }
}
