/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import java.util.List;
import java.util.UUID;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.el.ExpressionManager;
import org.operaton.bpm.engine.impl.mock.MockExpressionManager;

/**
 * Real Operaton engines on H2 for the testing-family verification tests, with the bridge plugin added: the released
 * testing family's mocks implement Fluxnova 7's own {@code JavaDelegate}/{@code ExecutionListener}/
 * {@code TaskListener} interfaces, not Operaton's, so a {@code camunda:delegateExpression} resolving to one needs
 * the bridge's parse-listener swap (the same one {@code fluxnovaTypedDelegateIsSwapped} proves) to be recognized as
 * a real Operaton delegate at invocation time. {@code ${name}} expressions resolve through Operaton's mock-aware
 * expression manager and the Fluxnova {@code Mocks} registry, which the bridge's {@code Mocks} class forwards to
 * Operaton's.
 */
final class TestingEngines {

    private TestingEngines() {}

    /** An engine with the mock-aware expression manager, a unique name and database, the job executor never activated. */
    static ProcessEngine startWithMocks(String prefix) {
        return start(prefix, new MockExpressionManager());
    }

    static ProcessEngine start(String prefix, ExpressionManager expressionManager) {
        String name = prefix + "-" + UUID.randomUUID();
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        // never activated: none of this family's tests need asynchronous jobs, which sidesteps the known
        // ProcessEngineImpl constructor race (the job executor must never be started before the engine object it is
        // built for is fully assigned; not activating it at all avoids the window entirely)
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("full");
        cfg.setEnforceHistoryTimeToLive(false);
        if (expressionManager != null) {
            cfg.setExpressionManager(expressionManager);
        }
        cfg.setProcessEnginePlugins(List.<ProcessEnginePlugin>of(new FluxnovaBridgePlugin()));
        return cfg.buildProcessEngine();
    }

    static void deploy(ProcessEngine engine, String resource, String xml) {
        engine.getRepositoryService()
                .createDeployment()
                .addString(resource, xml)
                .deploy();
    }

    /** A BPMN definitions document with the camunda extension namespace Operaton still reads natively, and a
     * {@code rejected} error declaration a boundary error event can reference. */
    static String bpmn(String processXml) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                             targetNamespace="http://operaton.org/extensions/fluxnova-bridge/testing">
                  <error id="rejected" errorCode="rejected"/>
                """ + processXml + """
                </definitions>
                """;
    }
}
