/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.a2a.internal.Json;
import io.github.kthoms.operaton.connector.a2a.server.A2aHttpResponse;
import io.github.kthoms.operaton.connector.a2a.server.A2aServer;
import io.github.kthoms.operaton.connector.a2a.server.A2aServerConfig;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.EventSubscriptionQueryImpl;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;

/**
 * The message {@code more-info} is caught by the skill process ({@code skill-input}) and started by another process
 * ({@code stray-start}). A follow-up message must only ever reach the waiting task: when the task stops waiting between
 * the server's check and the correlation, the follow-up must fail instead of starting the stray process.
 *
 * <p>The window between check and correlation is opened deterministically: a command interceptor of the test engine
 * lets a competing message reach the task right after the server read its event subscriptions, once.
 */
class A2aMessageStartEventTest {

    static final Map<String, List<String>> V1 = Map.of("A2A-Version", List.of("1.0"));

    /** Runs an action once, right after the next event subscription query of the engine. */
    static final class AfterNextSubscriptionQuery extends CommandInterceptor {
        final AtomicReference<Runnable> action = new AtomicReference<>();

        @Override
        public <T> T execute(Command<T> command) {
            T result = next.execute(command);
            if (command instanceof EventSubscriptionQueryImpl) {
                Runnable once = action.getAndSet(null);
                if (once != null) {
                    once.run();
                }
            }
            return result;
        }
    }

    static final AfterNextSubscriptionQuery INTERCEPTOR = new AfterNextSubscriptionQuery();
    static ProcessEngine engine;
    static A2aServer server;

    @BeforeAll
    static void start() {
        engine = TestEngines.build("a2a-start-event", new A2aPlugin(), List.of(new AbstractProcessEnginePlugin() {
            @Override
            public void preInit(ProcessEngineConfigurationImpl configuration) {
                configuration.setCustomPreCommandInterceptorsTxRequired(List.of(INTERCEPTOR));
            }
        }));
        for (String resource : List.of("skill-input", "stray-start")) {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/" + resource + ".bpmn")
                    .deploy();
        }
        server = new A2aServer(engine, config());
    }

    @AfterAll
    static void stop() {
        engine.close();
    }

    static A2aServerConfig config() {
        A2aServerConfig config = new A2aServerConfig();
        config.setName("Operaton agent");
        config.setDescription("Process agent");
        config.setBlockingTimeout(Duration.ofSeconds(5));
        config.setPollInterval(Duration.ofMillis(20));
        config.setAllowAnonymous(true);
        config.getSkills().put("ask", skill());
        return config;
    }

    static A2aServerConfig.Skill skill() {
        A2aServerConfig.Skill skill = new A2aServerConfig.Skill();
        skill.setProcessDefinitionKey("skill-input");
        skill.setDescription("Skill input");
        skill.setTags(List.of("test"));
        skill.setOutputVariables(List.of("result"));
        skill.setInputMessageName("more-info");
        return skill;
    }

    static JsonNode rpc(String method, String params) {
        A2aHttpResponse response = server.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"" + method + "\",\"params\":" + params + "}", V1);
        assertThat(response.status()).isEqualTo(200);
        return Json.parse(response.body(), "response");
    }

    static String followUp(String messageId, String taskId, String text) {
        return "{\"message\":{\"messageId\":\"" + messageId + "\",\"role\":\"ROLE_USER\",\"taskId\":\"" + taskId
                + "\",\"parts\":[{\"text\":\"" + text + "\"}]}}";
    }

    static String newTask() {
        JsonNode task = rpc(
                        "SendMessage",
                        "{\"message\":{\"messageId\":\"s-" + System.nanoTime()
                                + "\",\"role\":\"ROLE_USER\",\"parts\":[{\"text\":\"go\"}],\"metadata\":{\"skillId\":\"ask\"}},"
                                + "\"configuration\":{\"returnImmediately\":false}}")
                .at("/result/task");
        assertThat(task.at("/status/state").asText()).isEqualTo("TASK_STATE_INPUT_REQUIRED");
        return task.get("id").asText();
    }

    private static long strayInstances() {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("stray-start")
                .count();
    }

    @Test
    void aFollowUpReachesTheWaitingTaskAndStartsNothingElse() {
        String id = newTask();

        JsonNode done = rpc("SendMessage", followUp("f-ok", id, "2024")).at("/result/task");

        assertThat(done.at("/status/state").asText()).isEqualTo("TASK_STATE_COMPLETED");
        assertThat(strayInstances()).isZero();
    }

    @Test
    void aFollowUpThatLosesTheRaceFailsInsteadOfStartingTheStrayProcess() {
        String id = newTask();
        // right after the server confirmed that the task waits, a competing message consumes the subscription
        INTERCEPTOR.action.set(() -> engine.getRuntimeService()
                .createMessageCorrelation("more-info")
                .processInstanceId(id)
                .setVariable("a2aText", "competitor")
                .correlate());

        JsonNode response = rpc("SendMessage", followUp("f-late", id, "2025"));

        assertThat(INTERCEPTOR.action.get()).as("the race was staged").isNull();
        assertThat(response.at("/error/data/0/reason").asText()).isEqualTo("UNSUPPORTED_OPERATION");
        assertThat(response.at("/error/message").asText()).contains("not waiting for input any more");
        assertThat(strayInstances()).isZero();
    }

    @Test
    void theServerRefusesToStartOnAnEngineWithAnotherCorrelationBuilder() {
        // an engine with another builder class cannot be built from the supported versions, so the runtime service
        // is a stand-in whose correlation builder is foreign; nothing else of it is called by the check
        MessageCorrelationBuilder foreign = (MessageCorrelationBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {MessageCorrelationBuilder.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        org.operaton.bpm.engine.RuntimeService foreignRuntime =
                (org.operaton.bpm.engine.RuntimeService) Proxy.newProxyInstance(
                        getClass().getClassLoader(),
                        new Class<?>[] {org.operaton.bpm.engine.RuntimeService.class},
                        (proxy, method, args) -> {
                            if (method.getName().equals("createMessageCorrelation")) {
                                return foreign;
                            }
                            throw new UnsupportedOperationException("not part of this test: " + method.getName());
                        });
        ProcessEngine foreignEngine = (ProcessEngine) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {ProcessEngine.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getRuntimeService" -> foreignRuntime;
                        case "getHistoryService" -> engine.getHistoryService();
                        case "getProcessEngineConfiguration" -> engine.getProcessEngineConfiguration();
                        default ->
                            throw new UnsupportedOperationException("not part of this test: " + method.getName());
                    };
                });

        assertThatThrownBy(() -> new A2aServer(foreignEngine, config()))
                .isInstanceOf(A2aException.class)
                .hasMessageContaining("can be restricted to waiting executions");
    }
}
