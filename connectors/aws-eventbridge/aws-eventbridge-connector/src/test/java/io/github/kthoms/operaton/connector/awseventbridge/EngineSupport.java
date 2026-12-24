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

/** An embedded engine (H2) with the connect plugin and the given EventBridge plugin; process models as text. */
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

    /**
     * A process model with one service task, as XML.
     *
     * @param id process id
     * @param connector true for a connector task, false for the delegate expression of the operation
     * @param operation {@code eventbridge-put-events} or {@code eventbridge-schedule}
     * @param inputs input parameter name to expression
     * @param outputs output parameter name to expression (connector only)
     * @param next XML of what follows the task, an element with id {@code next} or {@code end}
     */
    public static String model(
            String id,
            boolean connector,
            String operation,
            Map<String, String> inputs,
            Map<String, String> outputs,
            String next) {
        StringBuilder io = new StringBuilder("<operaton:inputOutput>");
        inputs.forEach((name, expression) -> io.append("<operaton:inputParameter name=\"")
                .append(name)
                .append("\">")
                .append(expression)
                .append("</operaton:inputParameter>"));
        outputs.forEach((name, expression) -> io.append("<operaton:outputParameter name=\"")
                .append(name)
                .append("\">")
                .append(expression)
                .append("</operaton:outputParameter>"));
        io.append("</operaton:inputOutput>");
        String bean = operation.equals("eventbridge-put-events") ? "eventbridgePutEvents" : "eventbridgeSchedule";
        String task = connector
                ? "<serviceTask id=\"call\"><extensionElements><operaton:connector><operaton:connectorId>" + operation
                        + "</operaton:connectorId>" + io + "</operaton:connector></extensionElements></serviceTask>"
                : "<serviceTask id=\"call\" operaton:delegateExpression=\"${" + bean + "}\"><extensionElements>" + io
                        + "</extensionElements></serviceTask>";
        return "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                + " xmlns:operaton=\"http://operaton.org/schema/1.0/bpmn\" targetNamespace=\"test\">"
                + "<process id=\"" + id + "\" isExecutable=\"true\" operaton:historyTimeToLive=\"1\">"
                + "<startEvent id=\"start\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"call\"/>" + task
                + "<sequenceFlow id=\"f2\" sourceRef=\"call\" targetRef=\"" + (next == null ? "end" : "next") + "\"/>"
                + (next == null ? "" : next + "<sequenceFlow id=\"f3\" sourceRef=\"next\" targetRef=\"end\"/>")
                + "<endEvent id=\"end\"/></process></definitions>";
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
