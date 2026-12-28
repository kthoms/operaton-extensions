/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.finos.fluxnova.ai.mcp.server.registry.ToolConfig;
import org.finos.fluxnova.ai.mcp.server.registry.ToolRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.HistoricProcessInstance;

/**
 * The released {@code fluxnova-engine-plugins-ai-mcp-server:2.0.0} and {@code -ai-mcp-start-event:2.0.0} on
 * Operaton, through the bridge: the server plugin registers a real tool registry, the start-event plugin's parse
 * listener reads the {@code http://fluxnova.finos.org/schema/1.0/ai/mcp} extension-element namespace from a
 * deployed start event (confirming Operaton's parser does not reject it) and registers a tool, and invoking that
 * tool starts a process instance through {@code RuntimeService.createProcessInstanceByKey}.
 */
class AiMcpVerificationTest {

    private ProcessEngine engine;

    @AfterEach
    void closeEngine() {
        if (engine != null) {
            engine.close();
        }
    }

    private static final String FIXTURE = """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:mcp="http://fluxnova.finos.org/schema/1.0/ai/mcp"
                         targetNamespace="http://operaton.org/extensions/fluxnova-bridge/ai-mcp">
              <process id="greetProcess" isExecutable="true">
                <startEvent id="start" mcp:toolName="greet" mcp:description="Greets a user"
                            mcp:propagateBusinessKey="false">
                  <extensionElements>
                    <mcp:parameters>
                      <mcp:parameter paramName="name" paramType="string"/>
                    </mcp:parameters>
                    <mcp:returnVariables>
                      <mcp:returnVariable paramName="greeting" paramType="string"/>
                    </mcp:returnVariables>
                  </extensionElements>
                </startEvent>
                <sequenceFlow id="f1" sourceRef="start" targetRef="end"/>
                <endEvent id="end"/>
              </process>
            </definitions>
            """;

    @Test
    void mcpServerPluginStartsAndRegisters() {
        ToolRegistry toolRegistry = AiMcpEngines.newToolRegistry();
        AiMcpEngines.Started started = AiMcpEngines.start("mcp-server", toolRegistry);
        engine = started.engine();

        assertThat(started.serverPlugin().getToolRegistry()).isNotNull().isSameAs(toolRegistry);
        assertThat(toolRegistry.getToolCount()).isZero();
    }

    @Test
    void mcpStartEventExtractsToolDefinitionFromExtensionElements() {
        ToolRegistry toolRegistry = AiMcpEngines.newToolRegistry();
        AiMcpEngines.Started started = AiMcpEngines.start("mcp-start-event", toolRegistry);
        engine = started.engine();

        engine.getRepositoryService()
                .createDeployment()
                .addString("greet.bpmn", FIXTURE)
                .deploy();

        assertThat(toolRegistry.isRegistered("greet")).isTrue();
        ToolConfig config = toolRegistry.getToolConfig("greet");
        assertThat(config.description()).isEqualTo("Greets a user");
        assertThat(config.parameters()).containsOnlyKeys("name");
    }

    @Test
    void startEventTriggerStartsProcessInstance() throws Exception {
        ToolRegistry toolRegistry = AiMcpEngines.newToolRegistry();
        AiMcpEngines.Started started = AiMcpEngines.start("mcp-trigger", toolRegistry);
        engine = started.engine();

        engine.getRepositoryService()
                .createDeployment()
                .addString("greet.bpmn", FIXTURE)
                .deploy();

        ToolConfig config = toolRegistry.getToolConfig("greet");
        Object result = config.handler().execute(Map.of("name", "Ada"));

        assertThat(result).isNotNull();
        // the fixture has no wait state: the instance runs to completion inside executeWithVariablesInReturn, so it
        // is found in history, not among the running instances
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .count())
                .isEqualTo(1);
        HistoricProcessInstance instance =
                engine.getHistoryService().createHistoricProcessInstanceQuery().singleResult();
        assertThat(instance.getProcessDefinitionKey()).isEqualTo("greetProcess");
        assertThat(instance.getEndTime()).isNotNull();
    }
}
