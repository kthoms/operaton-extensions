/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** An embedded engine (H2) with the connect plugin and the given EventBridge plugin; process models from src/test/resources/bpmn (see ProcessSupport). */
public final class EngineSupport {

    private EngineSupport() {}

    /** A plugin pointing at LocalStack. */
    public static AwsEventbridgePlugin plugin() {
        LocalStackSupport.ensureStarted();
        return plugin(LocalStackSupport.config());
    }

    /** A plugin with the settings of a configuration. */
    public static AwsEventbridgePlugin plugin(AwsEventbridgeConfig config) {
        AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
        plugin.setEndpoint(config.getEndpoint());
        plugin.setRegion(config.getRegion());
        plugin.setAccessKey(config.getAccessKey());
        plugin.setSecretKey(config.getSecretKey());
        return plugin;
    }

    /**
     * A standalone in-memory engine (H2, job executor off) with the connect plugin and the given plugin, for tests that
     * build and close the engine themselves. The caller closes the engine, then the plugin.
     */
    public static ProcessEngine standalone(AwsEventbridgePlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = ProcessSupport.id("engine");
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        return configuration.buildProcessEngine();
    }

    public static ProcessEngineExtension engine(AwsEventbridgePlugin plugin) {
        return ProcessEngineExtension.builder()
                .closeEngineAfterAllTests()
                .configurator(configuration -> {
                    List<ProcessEnginePlugin> plugins = new ArrayList<>();
                    plugins.add(new ConnectProcessEnginePlugin());
                    plugins.add(plugin);
                    configuration.setProcessEnginePlugins(plugins);
                    configuration.setBeans(new HashMap<>());
                })
                .build();
    }

    /** The put-events inputs that read process variables of the same name. */
    public static Map<String, String> putEventsInputs() {
        Map<String, String> inputs = new java.util.LinkedHashMap<>();
        for (String name : new String[] {
            "eventBus", "source", "detailType", "detail", "resources", "time", "events", "deliveryMode", "entryFailure"
        }) {
            inputs.put(name, "${" + name + "}");
        }
        return inputs;
    }

    /** The schedule inputs that read process variables of the same name. */
    public static Map<String, String> scheduleInputs() {
        Map<String, String> inputs = new java.util.LinkedHashMap<>();
        for (String name : new String[] {
            "name",
            "group",
            "at",
            "targetArn",
            "roleArn",
            "input",
            "description",
            "actionAfterCompletion",
            "deliveryMode"
        }) {
            inputs.put(name, "${" + name + "}");
        }
        return inputs;
    }

    /** A fresh variable map where every named variable is present (null when not given). */
    public static Map<String, Object> variables(Map<String, String> inputs, Map<String, Object> given) {
        Map<String, Object> variables = new HashMap<>();
        inputs.keySet().forEach(name -> variables.put(name, null));
        variables.putAll(given);
        return variables;
    }
}
