/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) behind the webhook handler: the default 2000 (the width
 * of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A mapped value up to the limit is a
 * string variable, one character more is a JSON object value, and a delivery is never refused for the length of a value;
 * a limit outside 1 to 4000 stops the engine at startup; an engine without a JSON serializer answers 500 with an errorId
 * and starts nothing.
 */
class StringVariableLimitEngineTest {

    static ProcessEngine defaultLimit;
    static ProcessEngine raisedLimit;
    static ProcessEngine noSpin;
    static WebhookConnectorPlugin defaultPlugin;
    static WebhookConnectorPlugin raisedPlugin;
    static WebhookConnectorPlugin noSpinPlugin;

    @BeforeAll
    static void engines() {
        defaultPlugin = plugin(null);
        raisedPlugin = plugin(4000);
        noSpinPlugin = plugin(null);
        defaultLimit = build("webhook-limit-default", defaultPlugin, true);
        raisedLimit = build("webhook-limit-raised", raisedPlugin, true);
        noSpin = build("webhook-limit-nospin", noSpinPlugin, false);
    }

    @AfterAll
    static void stop() {
        defaultLimit.close();
        raisedLimit.close();
        noSpin.close();
    }

    private static WebhookConnectorPlugin plugin(Integer limit) {
        WebhookConnectorPlugin plugin = new WebhookConnectorPlugin();
        plugin.setRoutes(List.of(
                WebhookRoute.builder("keyed")
                        .processDefinitionKey("limit-starter")
                        .allowUnauthenticated(true)
                        .bodyFormat(BodyFormat.RAW)
                        .variable("payload", "body")
                        .idempotencyKey("header:X-Delivery")
                        .build(),
                WebhookRoute.builder("limit")
                        .processDefinitionKey("limit-starter")
                        .allowUnauthenticated(true)
                        .bodyFormat(BodyFormat.RAW)
                        .variable("payload", "body")
                        .variable("event", "header:X-Event")
                        .build()));
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, WebhookConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/limit.bpmn")
                .deploy();
        return engine;
    }

    private static WebhookResponse deliver(WebhookConnectorPlugin plugin, String body, String event) {
        return plugin.getHandler()
                .handle(WebhookRequest.builder("limit")
                        .header("Content-Type", "text/plain")
                        .header("X-Event", event)
                        .body(body)
                        .build());
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? defaultLimit : raisedLimit;
        WebhookConnectorPlugin plugin = "default".equals(engineName) ? defaultPlugin : raisedPlugin;
        String body = "b".repeat(length);
        String event = "e".repeat(length);

        WebhookResponse response = deliver(plugin, body, event);

        assertThat(response.status()).isEqualTo(202);
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(response.processInstanceId())
                .singleResult();
        for (String variable : new String[] {"payload", "event"}) {
            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), variable);
            if (string) {
                assertThat(stored).as(variable).isInstanceOf(StringValue.class);
            } else {
                assertThat(stored).as(variable).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
            }
            assertThat(stored.getValue()).isEqualTo(variable.equals("payload") ? body : event);
        }
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("payload")
                        .singleResult()
                        .getValue())
                .isEqualTo(body);
        engine.getRuntimeService().deleteProcessInstance(instance.getId(), "test done");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        WebhookConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("webhook-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        WebhookConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("webhook-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getHandler().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @Test
    void aValueThatNeedsAJsonObjectValueAnswers500AndStartsNothingWhenTheEngineHasNoSerializer() {
        WebhookResponse response = deliver(noSpinPlugin, "b".repeat(2001), "push");

        assertThat(response.status()).isEqualTo(500);
        assertThat(response.code()).isEqualTo("internal_error");
        assertThat(noSpin.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aShortDeliveryRunsWithoutSpin() {
        WebhookResponse response = deliver(noSpinPlugin, "b".repeat(2000), "push");

        assertThat(response.status()).isEqualTo(202);
        TypedValue stored = noSpin.getRuntimeService().getVariableTyped(response.processInstanceId(), "payload");
        assertThat(stored).isInstanceOf(StringValue.class);
        noSpin.getRuntimeService().deleteProcessInstance(response.processInstanceId(), "test done");
    }

    @Test
    void aRefusedValueClaimsNothingSoTheRetryWithTheSameKeyIsProcessed() {
        WebhookHandler handler = noSpinPlugin.getHandler();
        WebhookResponse refused = handler.handle(WebhookRequest.builder("keyed")
                .header("Content-Type", "text/plain")
                .header("X-Delivery", "d-1")
                .body("b".repeat(2001))
                .build());
        assertThat(refused.status()).isEqualTo(500);

        WebhookResponse retry = handler.handle(WebhookRequest.builder("keyed")
                .header("Content-Type", "text/plain")
                .header("X-Delivery", "d-1")
                .body("short")
                .build());

        assertThat(retry.status()).isEqualTo(202);
        assertThat(retry.code()).isNotEqualTo("duplicate");
        noSpin.getRuntimeService().deleteProcessInstance(retry.processInstanceId(), "test done");
    }
}
