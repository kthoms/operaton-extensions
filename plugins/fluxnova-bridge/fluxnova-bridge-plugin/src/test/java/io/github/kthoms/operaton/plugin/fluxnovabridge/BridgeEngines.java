/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** Real Operaton engines on H2, each with a unique name and database, with or without the bridge plugin. */
final class BridgeEngines {

    private BridgeEngines() {}

    /** A configuration with the bridge plugin (when not {@code null}) and the given beans for expressions. */
    static StandaloneInMemProcessEngineConfiguration configuration(
            String prefix, FluxnovaBridgePlugin bridge, Map<Object, Object> beans) {
        String name = prefix + "-" + UUID.randomUUID();
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("full");
        cfg.setEnforceHistoryTimeToLive(false);
        cfg.setBeans(beans);
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new SpinProcessEnginePlugin());
        if (bridge != null) {
            plugins.add(bridge);
        }
        cfg.setProcessEnginePlugins(plugins);
        return cfg;
    }

    static ProcessEngine withBridge(String prefix, Map<Object, Object> beans) {
        return configuration(prefix, new FluxnovaBridgePlugin(), beans).buildProcessEngine();
    }

    static ProcessEngine withoutBridge(String prefix, Map<Object, Object> beans) {
        return configuration(prefix, null, beans).buildProcessEngine();
    }

    /** Deploys BPMN or CMMN XML under {@code resource} (its extension selects the parser). */
    static void deploy(ProcessEngine engine, String resource, String xml) {
        engine.getRepositoryService()
                .createDeployment()
                .addString(resource, xml)
                .deploy();
    }

    /** A CMMN definitions document with the fluxnova extension namespace: case {@code key}, one human task. */
    static String cmmnWithHumanTask(String key, String humanTaskExtensions) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:fluxnova="http://fluxnova.org/schema/1.0/cmmn"
                             targetNamespace="http://operaton.org/test">
                  <case id="%s">
                    <casePlanModel id="plan">
                      <planItem id="PI_review" definitionRef="review"/>
                      <humanTask id="review">
                        <extensionElements>
                          %s
                        </extensionElements>
                      </humanTask>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key, humanTaskExtensions);
    }

    /** A BPMN definitions document with the fluxnova extension namespace around the given process XML. */
    static String bpmn(String processXml) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:fluxnova="http://fluxnova.org/schema/1.0/bpmn"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             targetNamespace="http://operaton.org/test">
                  <error id="E1" errorCode="E1"/>
                  <message id="go" name="go"/>
                  <message id="next" name="next"/>
                  <message id="leave" name="leave"/>
                """ + processXml + """
                </definitions>
                """;
    }
}
