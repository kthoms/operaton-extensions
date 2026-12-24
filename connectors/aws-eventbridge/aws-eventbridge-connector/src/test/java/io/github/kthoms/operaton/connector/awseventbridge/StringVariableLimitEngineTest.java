/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * CFG-9: text a delegate stores goes through the string-variable-limit: at the limit it is a string, one character over
 * it a JSON object value that reads back as the same string; without a JSON serializer in the engine an immediate call is
 * refused before it is made, because a failure to store the result after the events were accepted would make every job
 * retry put them again.
 */
class StringVariableLimitEngineTest {

    private static ProcessEngine build(AwsEventbridgePlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = ProcessSupport.id("limit");
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        return configuration.buildProcessEngine();
    }

    private static ProcessInstance put(ProcessEngine engine, String bus) {
        String id = ProcessSupport.id("put");
        ProcessSupport.deploy(
                engine,
                id,
                EngineSupport.model(
                        id, false, "eventbridge-put-events", EngineSupport.putEventsInputs(), Map.of(), null));
        Map<String, Object> variables = EngineSupport.variables(EngineSupport.putEventsInputs(), Map.of());
        variables.put("eventBus", bus);
        variables.put("source", "s");
        variables.put("detailType", "t");
        variables.put("detail", Map.of("k", "v"));
        variables.put("deliveryMode", "IMMEDIATE");
        return ProcessSupport.start(engine, id, variables);
    }

    private static TypedValue idsOf(ProcessEngine engine, ProcessInstance instance) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("eventbridgeEventIds")
                .singleResult()
                .getTypedValue();
    }

    @Test
    void theResultIsAStringAtTheLimitAndAJsonObjectValueOneCharacterOverIt() {
        String bus = LocalStackSupport.createBus("limit");
        LocalStackSupport.routeToQueue(bus);
        AwsEventbridgePlugin reference = EngineSupport.plugin();
        ProcessEngine referenceEngine = build(reference, true);
        int length;
        try {
            length = ((String) idsOf(referenceEngine, put(referenceEngine, bus)).getValue()).length();
        } finally {
            referenceEngine.close();
            reference.close();
        }

        for (int limit : new int[] {length, length - 1}) {
            AwsEventbridgePlugin plugin = EngineSupport.plugin();
            plugin.setStringVariableLimit(limit);
            ProcessEngine engine = build(plugin, true);
            try {
                TypedValue stored = idsOf(engine, put(engine, bus));

                if (limit == length) {
                    assertThat(stored.getType().getName()).isEqualTo("string");
                } else {
                    assertThat(stored.getType().getName()).isEqualTo("object");
                    assertThat(stored.getValue()).isInstanceOf(String.class);
                    assertThat((String) stored.getValue()).hasSize(length);
                }
            } finally {
                engine.close();
                plugin.close();
            }
        }
    }

    @Test
    void anImmediateCallIsRefusedBeforeTheCallWhenTheLimitIsLowAndTheEngineHasNoJsonSerializer() {
        String bus = LocalStackSupport.createBus("limit-refused");
        String sink = LocalStackSupport.routeToQueue(bus);
        AwsEventbridgePlugin plugin = EngineSupport.plugin();
        plugin.setStringVariableLimit(10);
        ProcessEngine engine = build(plugin, false);
        try {
            assertThatThrownBy(() -> put(engine, bus))
                    .hasMessageContaining("Refused the Amazon EventBridge operation 'eventbridge-put-events'")
                    .hasMessageContaining("string-variable-limit");

            assertThat(LocalStackSupport.countFor(sink, Duration.ofSeconds(2))).isZero();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void theDefaultLimitStoresTheResultAsAStringWithoutAJsonSerializer() {
        String bus = LocalStackSupport.createBus("limit-default");
        LocalStackSupport.routeToQueue(bus);
        AwsEventbridgePlugin plugin = EngineSupport.plugin();
        ProcessEngine engine = build(plugin, false);
        try {
            assertThat(idsOf(engine, put(engine, bus)).getType().getName()).isEqualTo("string");
        } finally {
            engine.close();
            plugin.close();
        }
    }
}
