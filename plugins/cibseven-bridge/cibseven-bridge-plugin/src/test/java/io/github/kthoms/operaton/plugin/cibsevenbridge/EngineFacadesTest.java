/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.context.Context;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import reference.ReferencePlugin;

/** The CIB seven configuration and engine views over Operaton's: live lists, identity, the current configuration. */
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
        CibsevenBridgePlugin bridge = new CibsevenBridgePlugin();
        bridge.setForeignPlugins(List.of(new ReferencePlugin()));
        ProcessEngine engine =
                BridgeEngines.configuration("engine-view", bridge, Map.of()).buildProcessEngine();
        try {
            org.cibseven.bpm.engine.ProcessEngine foreign =
                    Bridge.toForeign(engine, org.cibseven.bpm.engine.ProcessEngine.class);
            assertThat(foreign).isInstanceOf(org.cibseven.bpm.engine.impl.ProcessEngineImpl.class);
            ProcessEngineConfigurationImpl configuration =
                    ((org.cibseven.bpm.engine.impl.ProcessEngineImpl) foreign).getProcessEngineConfiguration();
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

            // the executor runs a CIB seven command as an Operaton command, handing it the CIB seven command context
            Object operatonContext = configuration
                    .getCommandExecutorTxRequired()
                    .execute(commandContext -> ((io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter<?>)
                                    commandContext)
                            .unwrap());
            assertThat(operatonContext).isInstanceOf(org.operaton.bpm.engine.impl.interceptor.CommandContext.class);
            assertThatThrownBy(
                            () -> configuration.getCommandExecutorTxRequired().execute(commandContext -> {
                                throw new org.cibseven.bpm.engine.exception.NotFoundException("absent");
                            }))
                    .as("a CIB seven exception crosses the Operaton command and comes back as itself")
                    .isExactlyInstanceOf(org.cibseven.bpm.engine.exception.NotFoundException.class)
                    .hasMessage("absent");
            assertThatThrownBy(configuration::getBeans)
                    .isInstanceOf(UnsupportedOperationException.class)
                    .hasMessage("not implemented in the CIB seven bridge: ProcessEngineConfigurationImpl#getBeans");
        } finally {
            engine.close();
        }
    }
}
