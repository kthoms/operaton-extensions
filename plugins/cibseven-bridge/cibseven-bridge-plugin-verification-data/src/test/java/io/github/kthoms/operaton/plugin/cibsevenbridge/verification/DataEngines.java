/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.el.ExpressionManager;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** Operaton engines on H2 for the verification tests, each with a unique name and database, and the bridge plugin. */
final class DataEngines {

    private DataEngines() {}

    /**
     * An engine with the bridge plugin and Spin (bpm-data stores lists and maps as JSON object values).
     *
     * @param beans the objects {@code ${name}} expressions resolve to, or {@code null} when {@code expressionManager}
     *     is given
     * @param expressionManager the engine's expression manager (mockito's mocks need the mock-aware one), or
     *     {@code null} for the default one
     */
    static ProcessEngine start(String prefix, Map<Object, Object> beans, ExpressionManager expressionManager) {
        String name = prefix + "-" + UUID.randomUUID();
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("none");
        cfg.setEnforceHistoryTimeToLive(false);
        if (beans != null) {
            cfg.setBeans(beans);
        }
        if (expressionManager != null) {
            cfg.setExpressionManager(expressionManager);
        }
        cfg.setProcessEnginePlugins(
                List.<ProcessEnginePlugin>of(new SpinProcessEnginePlugin(), new CibsevenBridgePlugin()));
        return cfg.buildProcessEngine();
    }

    /** The CIB seven view of an engine: what an extension's code sees. */
    static org.cibseven.bpm.engine.ProcessEngine foreign(ProcessEngine engine) {
        return Bridge.toForeign(engine, org.cibseven.bpm.engine.ProcessEngine.class);
    }

    /** A BPMN definitions document with the camunda extension namespace around the given process XML. */
    static String bpmn(String processXml) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                             targetNamespace="http://operaton.org/test">
                  <error id="rejected" errorCode="rejected"/>
                """ + processXml + """
                </definitions>
                """;
    }

    static void deploy(ProcessEngine engine, String resource, String xml) {
        engine.getRepositoryService()
                .createDeployment()
                .addString(resource, xml)
                .deploy();
    }
}
