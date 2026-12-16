/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.aillm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.aillm.tool.BeanMethodTool;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": an agent with tools
 * may change another system, and the answer it stores is converted after the tools ran. On an engine
 * without a JSON serializer (no Spin JSON) a long answer cannot be stored; the conversion would fail
 * after the tools ran and every job retry would run them again. The agent with tools and a {@code
 * resultVariable} is therefore refused before the model or a tool is called; a prompt, which changes
 * nothing, still works.
 */
class AgentWithoutJsonSerializerEngineTest {

    static final LlmStubServer STUB = new LlmStubServer();
    static final AtomicInteger TOOL_CALLS = new AtomicInteger();
    static ProcessEngine engine;

    /** Tool target that counts how often it changed something. */
    public static class Orders {
        public String cancel(String orderId) {
            TOOL_CALLS.incrementAndGet();
            return "Order " + orderId + " cancelled";
        }
    }

    @BeforeAll
    static void startEngine() {
        AiLlmPlugin plugin = TestEngines.plugin(STUB)
                .addTool(BeanMethodTool.of("order_status", "Cancels an order", new Orders(), "cancel"));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("llm-no-spin");
        configuration.setJdbcUrl("jdbc:h2:mem:llm-no-spin;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        plugins.add(plugin); // no SpinProcessEnginePlugin
        configuration.setProcessEnginePlugins(plugins);
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/llm-agent.bpmn")
                .addClasspathResource("bpmn/llm-agent-no-result-variable.bpmn")
                .addClasspathResource("bpmn/llm-agent-no-tools.bpmn")
                .addClasspathResource("bpmn/llm-prompt-result-variable.bpmn")
                .deploy();
    }

    @AfterAll
    static void stop() {
        engine.close();
        STUB.close();
    }

    @BeforeEach
    void reset() {
        STUB.reset();
        TOOL_CALLS.set(0);
    }

    @Test
    void anAgentWithToolsIsRefusedBeforeTheModelOrAToolIsCalled() {
        STUB.replyToolCall("c1", "order_status", "{\"orderId\":\"A-42\"}").replyText("Cancelled.");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("llm-agent", Map.of("question", "Cancel it", "orderId", "A-42")))
                .hasStackTraceContaining(
                        "Refused the agent with tools and a resultVariable before the model or any tool")
                .hasStackTraceContaining("needs the Spin JSON serializer in the engine")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");

        assertThat(STUB.requests()).isEmpty();
        assertThat(TOOL_CALLS).hasValue(0);
    }

    @Test
    void aPromptStillWorksWithoutAJsonSerializer() {
        STUB.replyText("Hello");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("llm-prompt-result-variable");

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "answer"))
                .isEqualTo("Hello");
        assertThat(STUB.requests()).hasSize(1);
    }

    /**
     * Without a resultVariable the agent converts nothing with LongText (the answer is only an output
     * value), so the guard does not apply: the tools run and the call completes.
     */
    @Test
    void anAgentWithToolsButWithoutResultVariableIsNotGuarded() {
        STUB.replyToolCall("c1", "order_status", "{\"orderId\":\"A-42\"}").replyText("Cancelled.");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "llm-agent-no-result-variable", Map.of("question", "Cancel it", "orderId", "A-42"));

        assertThat(TOOL_CALLS).hasValue(1);
        assertThat(STUB.requests()).hasSize(2);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "agentText"))
                .isEqualTo("Cancelled.");
    }

    /** No tools, no remote write: a resultVariable is allowed and the answer is stored. */
    @Test
    void anAgentWithoutToolsButWithResultVariableStillWorks() {
        STUB.replyText("Hello");

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("llm-agent-no-tools", Map.of("question", "Hi"));

        assertThat(TOOL_CALLS).hasValue(0);
        assertThat(STUB.requests()).hasSize(1);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "answer"))
                .isEqualTo("Hello");
    }
}
