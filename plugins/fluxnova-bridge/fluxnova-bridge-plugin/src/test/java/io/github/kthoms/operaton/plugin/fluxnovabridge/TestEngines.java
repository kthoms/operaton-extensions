/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.List;
import java.util.UUID;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** Real Operaton engines on H2 for the tests: no bridge plugin (the facades work without it). */
final class TestEngines {

    private TestEngines() {}

    /** An in-memory engine with Spin (JSON object values), a unique name and a unique database. */
    static ProcessEngine inMemory(String prefix) {
        String name = prefix + "-" + UUID.randomUUID();
        return build(name, "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
    }

    /** An engine named {@code name} on the given JDBC URL (a file database survives the engine). */
    static ProcessEngine build(String name, String jdbcUrl) {
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl(jdbcUrl);
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("full");
        // the fixtures are short-lived test models: no historyTimeToLive required on each of them
        cfg.setEnforceHistoryTimeToLive(false);
        cfg.setProcessEnginePlugins(List.<ProcessEnginePlugin>of(new SpinProcessEnginePlugin()));
        return cfg.buildProcessEngine();
    }

    /** The foreign facade of an Operaton engine. */
    static org.finos.fluxnova.bpm.engine.ProcessEngine facade(ProcessEngine engine) {
        return Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);
    }

    /** A process that waits in a user task {@code task}. */
    static BpmnModelInstance waitingProcess(String key) {
        return Bpmn.createExecutableProcess(key)
                .startEvent("start")
                .userTask("task")
                .endEvent("end")
                .done();
    }

    /** Deploys an Operaton model through Operaton. */
    static void deploy(ProcessEngine engine, String resource, BpmnModelInstance model) {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(resource, model)
                .deploy();
    }
}
