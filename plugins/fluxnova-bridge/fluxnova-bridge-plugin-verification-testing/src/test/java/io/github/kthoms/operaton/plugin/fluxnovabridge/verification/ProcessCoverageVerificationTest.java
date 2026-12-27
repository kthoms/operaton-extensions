/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.UUID;
import org.finos.fluxnova.bpm.test.core.model.DefaultCollector;
import org.finos.fluxnova.bpm.test.core.model.Model;
import org.finos.fluxnova.bpm.test.core.model.Run;
import org.finos.fluxnova.bpm.test.core.model.Suite;
import org.finos.fluxnova.bpm.test.engine.ExecutionContextModelProvider;
import org.finos.fluxnova.bpm.test.engine.ProcessCoverageInMemProcessEngineConfiguration;
import org.finos.fluxnova.bpm.test.engine.ProcessEngineAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * The released {@code fluxnova-bpm-testing-process-coverage:2.0.0} on an Operaton engine: its configuration
 * subclass wires {@code ElementCoverageParseListener} and {@code CompensationEventCoverageHandler} into the real
 * (Operaton-backed) {@code ProcessEngineConfigurationImpl} during {@code init()}, the adapter binds a collector to
 * the already-parsed listener, and the collector counts flow nodes and sequence flows taken against the model's
 * total, read back from Operaton through the bridge's {@code getBpmnModelInstance}.
 */
class ProcessCoverageVerificationTest {

    private ProcessEngine engine;

    @AfterEach
    void closeEngine() {
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    void processCoverageReportCountsNodes() {
        String name = "coverage-" + UUID.randomUUID();
        ProcessCoverageInMemProcessEngineConfiguration cfg = new ProcessCoverageInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("full");
        cfg.setEnforceHistoryTimeToLive(false);

        org.finos.fluxnova.bpm.engine.ProcessEngine foreignEngine = cfg.buildProcessEngine();
        engine = Bridge.toOperaton(foreignEngine, ProcessEngine.class);

        DefaultCollector collector = new DefaultCollector(new ExecutionContextModelProvider());
        // the parse listener was added to the configuration during init(): the adapter finds and binds it now that
        // the engine object exists
        new ProcessEngineAdapter(foreignEngine, collector).initializeListeners();

        Suite suite = collector.createSuite(new Suite("suite", "suite"));
        collector.setActiveSuite(suite);
        Run run = collector.createRun(new Run("run", "run"), "suite");
        collector.setActiveRun(run);

        // a fixture with a branch: 5 flow nodes (start, gateway, taskA, taskB, end) and 5 sequence flows (start-gw,
        // gw-A, gw-B, A-end, B-end) = 10 elements in total; only the taskA branch is walked (7 elements)
        engine.getRepositoryService()
                .createDeployment()
                .addString("branching.bpmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     targetNamespace="http://operaton.org/extensions/fluxnova-bridge/coverage">
                          <process id="branching" isExecutable="true">
                            <startEvent id="start"/>
                            <sequenceFlow id="toGateway" sourceRef="start" targetRef="gateway"/>
                            <exclusiveGateway id="gateway" default="toB"/>
                            <sequenceFlow id="toA" sourceRef="gateway" targetRef="taskA">
                              <conditionExpression xsi:type="tFormalExpression"
                                  xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">${takeA}</conditionExpression>
                            </sequenceFlow>
                            <sequenceFlow id="toB" sourceRef="gateway" targetRef="taskB"/>
                            <task id="taskA"/>
                            <task id="taskB"/>
                            <sequenceFlow id="aToEnd" sourceRef="taskA" targetRef="end"/>
                            <sequenceFlow id="bToEnd" sourceRef="taskB" targetRef="end"/>
                            <endEvent id="end"/>
                          </process>
                        </definitions>
                        """)
                .deploy();

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "branching",
                        org.operaton.bpm.engine.variable.Variables.createVariables()
                                .putValue("takeA", true));

        Model model = collector.getModels().stream()
                .filter(m -> m.getKey().equals("branching"))
                .findFirst()
                .orElseThrow();
        assertThat(model.getTotalElementCount()).isEqualTo(10);
        assertThat(run.calculateCoverage(model)).isCloseTo(0.7, within(0.0001));
    }
}
