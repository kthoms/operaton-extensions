/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.providers.memory.Flag;
import dev.openfeature.sdk.providers.memory.InMemoryProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Builds embedded engines with the plugin and the small processes the tests deploy. Closes what it built. */
final class Engines implements AutoCloseable {

    private final List<ProcessEngine> engines = new ArrayList<>();

    ProcessEngine start(FeatureFlagsPlugin plugin) {
        return start(plugin, configuration -> {});
    }

    /** Same as {@link #start(FeatureFlagsPlugin)}, with {@code customize} applied to the configuration first. */
    ProcessEngine start(FeatureFlagsPlugin plugin, Consumer<ProcessEngineConfigurationImpl> customize) {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("flags-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        customize.accept(configuration);
        ProcessEngine engine = configuration.buildProcessEngine();
        synchronized (engines) {
            engines.add(engine);
        }
        return engine;
    }

    /** A plugin in a domain of its own, with the provider bound by the plugin. */
    static FeatureFlagsPlugin plugin(FeatureProvider provider, String... contextVariables) {
        FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
        plugin.setDomain("test-" + UUID.randomUUID());
        plugin.setProvider(provider);
        plugin.setContextVariables(List.of(contextVariables));
        return plugin;
    }

    static InMemoryProvider provider(Map<String, Flag<?>> flags) {
        return new InMemoryProvider(flags);
    }

    /** Start, then an exclusive gateway on {@code condition}, leading to the user tasks {@code yes} or {@code no}. */
    static BpmnModelInstance gateway(String key, String condition) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .exclusiveGateway("decide")
                .condition("yes", condition)
                .userTask("yes")
                .endEvent()
                .moveToLastGateway()
                .condition("no", "${!(" + condition.substring(2, condition.length() - 1) + ")}")
                .userTask("no")
                .endEvent()
                .done();
    }

    static void deploy(ProcessEngine engine, String key, BpmnModelInstance model) {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(key + ".bpmn", model)
                .deploy();
    }

    /** The id of the one active user task of the instance. */
    static String activeTask(ProcessEngine engine, String processInstanceId) {
        return engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .singleResult()
                .getTaskDefinitionKey();
    }

    @Override
    public void close() {
        engines.forEach(ProcessEngine::close);
        engines.clear();
    }
}
