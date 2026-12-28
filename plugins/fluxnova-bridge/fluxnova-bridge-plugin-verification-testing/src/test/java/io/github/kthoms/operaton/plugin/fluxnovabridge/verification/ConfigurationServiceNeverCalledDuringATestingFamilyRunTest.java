/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.lang.reflect.Field;
import org.finos.fluxnova.bpm.engine.ConfigurationService;
import org.finos.fluxnova.bpm.engine.impl.ConfigurationServiceImpl;
import org.finos.fluxnova.bpm.engine.impl.ProcessEngineImpl;
import org.finos.fluxnova.bpm.test.mockito.FluxnovaMockito;
import org.finos.fluxnova.bpm.test.mockito.mock.FluentJavaDelegateMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * {@code ConfigurationServiceIsExposedOrExceptedTest} (fluxnova-bridge-plugin) proves no verified family's code
 * REFERENCES the Configuration API, by a static grep of {@code foreign-references.txt}. This proves the companion
 * runtime claim: across one full real process run that also exercises the testing family's own real API ({@code
 * FluxnovaMockito}, the {@code -mockito} artifact; see {@code MockitoVerificationTest}), the Configuration API
 * facade the bridge lazily creates ({@code ConfigurationServiceImpl}) is never actually invoked — a Mockito spy
 * wrapping a real instance is injected into the running engine's lazily-created singleton field before the run, and
 * zero interactions with it afterwards is the proof, not a classpath/text search.
 */
class ConfigurationServiceNeverCalledDuringATestingFamilyRunTest {

    private ProcessEngine engine;

    @AfterEach
    void closeEngine() {
        FluxnovaMockito.reset();
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    void configurationServiceStaysUncalledThroughAFullProcessRunWithAMockedDelegate() throws Exception {
        engine = TestingEngines.startWithMocks("configuration-service-check");
        org.finos.fluxnova.bpm.engine.ProcessEngine foreign =
                Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);

        ConfigurationService spy = Mockito.spy(new ConfigurationServiceImpl());
        replaceConfigurationService(foreign, spy);

        TestingEngines.deploy(engine, "worker.bpmn", TestingEngines.bpmn("""
                <process id="worker" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" camunda:delegateExpression="${worker}"/>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="wait"/>
                  <userTask id="wait"/>
                </process>
                """));
        FluentJavaDelegateMock worker = FluxnovaMockito.registerJavaDelegateMock("worker");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("worker");

        assertThat(instance.isEnded()).isFalse();
        FluxnovaMockito.verifyJavaDelegateMock("worker").executed();

        Mockito.verifyNoInteractions(spy);
        // the replacement actually took effect (not a silently-ignored reflective set on the wrong object)
        assertThat(foreign.getConfigurationService()).isSameAs(spy);
    }

    /**
     * Replaces the running engine's lazily-created {@code ConfigurationService} with {@code replacement}, through
     * the protected {@code ProcessEngineImpl#configurationService} field (there is no setter, by design: the field
     * is assigned once, lazily, from inside {@code getConfigurationService()} itself).
     */
    private static void replaceConfigurationService(
            org.finos.fluxnova.bpm.engine.ProcessEngine foreign, ConfigurationService replacement) throws Exception {
        Field field = ProcessEngineImpl.class.getDeclaredField("configurationService");
        field.setAccessible(true);
        field.set(foreign, replacement);
    }
}
