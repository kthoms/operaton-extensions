/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import java.util.ArrayList;
import java.util.List;
import org.cibseven.bpm.engine.ProcessEngineConfiguration;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.cibseven.bpm.engine.spring.bridge.SpringProcessEngineConfigurationFacade;
import org.junit.jupiter.api.Test;

/** The mapping this module registers: Operaton's Spring configuration and CIB seven's. */
class SpringConfigurationMappingTest {

    @Test
    void operatonSpringConfigurationConvertsToTheSpringViewForEveryConfigurationSlot() {
        org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration operaton =
                new org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration();
        operaton.setProcessEngineName("spring-view");

        SpringProcessEngineConfiguration view = Bridge.toForeign(operaton, SpringProcessEngineConfiguration.class);

        assertThat(view).isInstanceOf(SpringProcessEngineConfigurationFacade.class);
        assertThat(Bridge.toForeign(operaton, ProcessEngineConfigurationImpl.class))
                .isSameAs(view);
        assertThat(Bridge.toForeign(operaton, ProcessEngineConfiguration.class)).isSameAs(view);
        assertThat(Bridge.toOperaton(view, org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class))
                .isSameAs(operaton);
        assertThat(ProcessEngineConfigurationImpl.operatonOf(view)).isSameAs(operaton);
    }

    @Test
    void theViewWorksOnTheOperatonConfigurationFromTheStart() {
        org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration operaton =
                new org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration();
        SpringProcessEngineConfiguration view = Bridge.toForeign(operaton, SpringProcessEngineConfiguration.class);
        BpmnParseListener listener = new AbstractBpmnParseListener() {};

        view.setProcessEngineName("set-through-the-view");
        List<BpmnParseListener> listeners = new ArrayList<>();
        view.setCustomPostBPMNParseListeners(listeners);
        view.getCustomPostBPMNParseListeners().add(listener);

        assertThat(operaton.getProcessEngineName()).isEqualTo("set-through-the-view");
        assertThat(view.getProcessEngineName()).isEqualTo("set-through-the-view");
        assertThat(operaton.getCustomPostBPMNParseListeners()).hasSize(1);
        assertThat(Bridge.toForeign(operaton.getCustomPostBPMNParseListeners().get(0), BpmnParseListener.class))
                .isSameAs(listener);
        assertThat(view.getCustomPostBPMNParseListeners()).containsExactly(listener);
    }

    @Test
    void theViewIsNotBuiltByTheBridge() {
        SpringProcessEngineConfiguration view = Bridge.toForeign(
                new org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration(),
                SpringProcessEngineConfiguration.class);

        assertThatThrownBy(view::buildProcessEngine)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage(
                        "not implemented in the CIB seven bridge: ProcessEngineConfigurationImpl#buildProcessEngine");
    }

    @Test
    void anInstantiatedSpringConfigurationIsBackedByItsOwnOperatonHost() {
        SpringProcessEngineConfiguration configuration = new SpringProcessEngineConfiguration();
        configuration.setProcessEngineName("hosted");

        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl host =
                ProcessEngineConfigurationImpl.operatonOf(configuration);

        assertThat(host).isInstanceOf(org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration.class);
        assertThat(host.getProcessEngineName()).isEqualTo("hosted");
        assertThat(Bridge.toOperaton(
                        configuration, org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class))
                .isSameAs(host);
        assertThat(Bridge.toForeign(host, ProcessEngineConfigurationImpl.class)).isSameAs(configuration);
    }
}
