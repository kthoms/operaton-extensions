/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.test.junit5.ProcessEngineExtension;
import org.finos.fluxnova.bpm.test.mockito.FluxnovaMockito;
import org.finos.fluxnova.bpm.test.mockito.mock.FluentJavaDelegateMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The bridge's own ported {@code ProcessEngineExtension} (part of the bridged API, {@code fluxnova-bpm-junit5})
 * builds and tears down an embedded Operaton engine within one test's lifecycle, side by side with the released
 * testing family's {@code FluxnovaMockito} on the same engine: the two parts of the Fluxnova surface this bridge
 * exposes (ported API, released extension) cooperate on one classpath.
 *
 * <p>The job executor is never activated by {@code fluxnova.cfg.xml} (see {@code jobExecutorActivate=false}): this
 * test builds exactly one engine and never restarts it, so the known {@code ProcessEngineImpl} constructor race
 * (the job executor auto-starting before the {@code processEngine} field is assigned) never applies here, but the
 * same discipline as the batch family's restart test is kept: never rely on the configuration's own auto-start.
 */
@ExtendWith(ProcessEngineExtension.class)
class JUnit5ExtensionTest {

    @AfterEach
    void resetMocks() {
        FluxnovaMockito.reset();
    }

    @Test
    void junit5ExtensionStartsAndStopsEmbeddedEngine(ProcessEngine engine) {
        assertThat(engine).isNotNull();
        assertThat(engine.getName()).isEqualTo("fluxnova-bridge-verification-testing");
        assertThat(engine.getRuntimeService()).isNotNull();

        engine.getRepositoryService()
                .createDeployment()
                .addString("worker.bpmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                                     targetNamespace="http://operaton.org/extensions/fluxnova-bridge/testing">
                          <process id="worker" isExecutable="true">
                            <startEvent id="start"/>
                            <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                            <serviceTask id="work" camunda:delegateExpression="${worker}"/>
                            <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                            <endEvent id="end"/>
                          </process>
                        </definitions>
                        """)
                .deploy();

        FluentJavaDelegateMock worker = FluxnovaMockito.registerJavaDelegateMock("worker");
        engine.getRuntimeService().startProcessInstanceByKey("worker");
        FluxnovaMockito.verifyJavaDelegateMock(worker).executed();
    }
}
