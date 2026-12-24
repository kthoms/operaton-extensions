/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.camundabridge.core.Bridge;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.camunda.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.camunda.bpm.engine.impl.context.Context;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import reference.ReferencePlugin;

/** The Camunda 7 configuration and engine views over Operaton's: live lists, identity, the current configuration. */
class EngineFacadesTest {

    @Test
    void listViewsAreLiveInBothDirections() {
        StandaloneInMemProcessEngineConfiguration operaton = new StandaloneInMemProcessEngineConfiguration();
        ProcessEngineConfigurationImpl facade = ProcessEngineConfigurationImpl.of(operaton);
        assertThat(facade).isSameAs(ProcessEngineConfigurationImpl.of(operaton));
        assertThat(facade.getCustomPreBPMNParseListeners()).isNull();

        List<BpmnParseListener> mine = new ArrayList<>();
        facade.setCustomPreBPMNParseListeners(mine);
        BpmnParseListener added = new AbstractBpmnParseListener();
        mine.add(added);

        assertThat(operaton.getCustomPreBPMNParseListeners()).hasSize(1);
        assertThat(Bridge.toForeign(operaton.getCustomPreBPMNParseListeners().get(0), BpmnParseListener.class))
                .isSameAs(added);
        assertThat(facade.getCustomPreBPMNParseListeners()).isSameAs(mine);

        List<org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener> operatonList = new ArrayList<>();
        operaton.setCustomPostBPMNParseListeners(operatonList);
        List<BpmnParseListener> view = facade.getCustomPostBPMNParseListeners();
        BpmnParseListener viaView = new AbstractBpmnParseListener();
        view.add(viaView);
        assertThat(operatonList).hasSize(1);
        assertThat(view.get(0)).isSameAs(viaView);
        view.remove(0);
        assertThat(operatonList).isEmpty();
        facade.setCustomPostBPMNParseListeners(view);
        assertThat(operaton.getCustomPostBPMNParseListeners()).isSameAs(operatonList);
    }

    @Test
    void engineViewAndCurrentConfiguration() {
        assertThat(Context.getProcessEngineConfiguration()).isNull();
        CamundaBridgePlugin bridge = new CamundaBridgePlugin();
        bridge.setForeignPlugins(List.of(new ReferencePlugin()));
        ProcessEngine engine =
                BridgeEngines.configuration("engine-view", bridge, Map.of()).buildProcessEngine();
        try {
            org.camunda.bpm.engine.ProcessEngine foreign =
                    Bridge.toForeign(engine, org.camunda.bpm.engine.ProcessEngine.class);
            assertThat(foreign).isInstanceOf(org.camunda.bpm.engine.impl.ProcessEngineImpl.class);
            ProcessEngineConfigurationImpl configuration =
                    ((org.camunda.bpm.engine.impl.ProcessEngineImpl) foreign).getProcessEngineConfiguration();
            assertThat(configuration)
                    .isSameAs(ProcessEngineConfigurationImpl.of(
                            (org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                                    engine.getProcessEngineConfiguration()));
            assertThat(foreign.getName()).isEqualTo(engine.getName());

            ProcessEngineConfigurationImpl inCommand =
                    ((org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                                    engine.getProcessEngineConfiguration())
                            .getCommandExecutorTxRequired()
                            .execute(commandContext -> Context.getProcessEngineConfiguration());
            assertThat(inCommand).isSameAs(configuration);

            // the executor runs a Camunda 7 command as an Operaton command, handing it the Camunda 7 command context
            Object operatonContext = configuration
                    .getCommandExecutorTxRequired()
                    .execute(commandContext -> ((io.github.kthoms.operaton.plugin.camundabridge.core.Adapter<?>)
                                    commandContext)
                            .unwrap());
            assertThat(operatonContext).isInstanceOf(org.operaton.bpm.engine.impl.interceptor.CommandContext.class);
            assertThatThrownBy(
                            () -> configuration.getCommandExecutorTxRequired().execute(commandContext -> {
                                throw new org.camunda.bpm.engine.exception.NotFoundException("absent");
                            }))
                    .as("a Camunda 7 exception crosses the Operaton command and comes back as itself")
                    .isExactlyInstanceOf(org.camunda.bpm.engine.exception.NotFoundException.class)
                    .hasMessage("absent");
            assertThatThrownBy(configuration::getBeans)
                    .isInstanceOf(UnsupportedOperationException.class)
                    .hasMessage("not implemented in the Camunda 7 bridge: ProcessEngineConfigurationImpl#getBeans");
        } finally {
            engine.close();
        }
    }
}
