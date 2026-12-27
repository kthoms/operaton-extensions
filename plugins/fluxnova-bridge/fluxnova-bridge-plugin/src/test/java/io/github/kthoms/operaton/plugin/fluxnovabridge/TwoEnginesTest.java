/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.internal.DelegateSwapParseListener;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import reference.ReferencePlugin;

/** One bridge plugin instance serves two engines: no state of one engine reaches the other. */
class TwoEnginesTest {

    private static final String GREETING = BridgeEngines.bpmn("""
            <process id="greet" isExecutable="true">
              <startEvent id="start"/>
              <sequenceFlow id="f1" sourceRef="start" targetRef="greetTask"/>
              <serviceTask id="greetTask" fluxnova:class="reference.GreetingDelegate"/>
              <sequenceFlow id="f2" sourceRef="greetTask" targetRef="wait"/>
              <userTask id="wait"/>
              <sequenceFlow id="f3" sourceRef="wait" targetRef="end"/>
              <endEvent id="end"/>
            </process>
            """);

    @Test
    void onePluginInstanceOnTwoEngines() {
        ReferencePlugin plugin = new ReferencePlugin();
        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(plugin));
        ProcessEngine first =
                BridgeEngines.configuration("first", bridge, Map.of()).buildProcessEngine();
        ProcessEngine second =
                BridgeEngines.configuration("second", bridge, Map.of()).buildProcessEngine();
        try {
            BridgeEngines.deploy(first, "greet.bpmn", GREETING);
            assertThat(second.getRepositoryService()
                            .createProcessDefinitionQuery()
                            .count())
                    .isZero();
            BridgeEngines.deploy(second, "greet.bpmn", GREETING);

            String a = first.getRuntimeService()
                    .startProcessInstanceByKey("greet", Map.of("name", "Ada"))
                    .getId();
            String b = second.getRuntimeService()
                    .startProcessInstanceByKey("greet", Map.of("name", "Grace"))
                    .getId();
            assertThat(first.getRuntimeService().getVariable(a, "greeting")).isEqualTo("Hello Ada");
            assertThat(second.getRuntimeService().getVariable(b, "greeting")).isEqualTo("Hello Grace");
            assertThat(first.getRuntimeService().createProcessInstanceQuery().count())
                    .isEqualTo(1);

            ProcessEngineConfigurationImpl firstCfg =
                    (ProcessEngineConfigurationImpl) first.getProcessEngineConfiguration();
            ProcessEngineConfigurationImpl secondCfg =
                    (ProcessEngineConfigurationImpl) second.getProcessEngineConfiguration();
            DelegateSwapParseListener firstSwap = swapListener(firstCfg);
            DelegateSwapParseListener secondSwap = swapListener(secondCfg);
            assertThat(firstSwap).isNotSameAs(secondSwap);

            org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl firstFacade =
                    org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(firstCfg);
            org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl secondFacade =
                    org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(secondCfg);
            assertThat(firstFacade).isNotEqualTo(secondFacade);
            assertThat(firstFacade.getProcessEngineName()).isEqualTo(first.getName());
            assertThat(secondFacade.getProcessEngineName()).isEqualTo(second.getName());
            assertThat(plugin.lifecycle())
                    .containsExactly(
                            "preInit:" + first.getName(),
                            "postInit:" + first.getName(),
                            "postProcessEngineBuild:" + first.getName(),
                            "preInit:" + second.getName(),
                            "postInit:" + second.getName(),
                            "postProcessEngineBuild:" + second.getName());
        } finally {
            first.close();
            second.close();
        }
    }

    private static DelegateSwapParseListener swapListener(ProcessEngineConfigurationImpl cfg) {
        List<BpmnParseListener> swaps = cfg.getCustomPostBPMNParseListeners().stream()
                .filter(DelegateSwapParseListener.class::isInstance)
                .toList();
        assertThat(swaps).hasSize(1);
        return (DelegateSwapParseListener) swaps.get(0);
    }
}
