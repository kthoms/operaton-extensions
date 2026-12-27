/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.finos.fluxnova.bpm.engine.ProcessEngineException;
import org.finos.fluxnova.bpm.engine.ProcessEngines;
import org.finos.fluxnova.bpm.engine.RuntimeService;
import org.finos.fluxnova.bpm.engine.runtime.ProcessInstance;
import org.finos.fluxnova.bpm.engine.runtime.ProcessInstanceQuery;
import org.finos.fluxnova.bpm.engine.variable.Variables;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.model.bpmn.Bpmn;

/** The {@code RuntimeService} facade on a real H2 engine: exact values in, exact values out. */
class RuntimeServiceRoundTripTest {

    private ProcessEngine engine;
    private RuntimeService runtime;

    @BeforeEach
    void startEngine() {
        engine = TestEngines.inMemory("runtime");
        TestEngines.deploy(
                engine,
                "order.bpmn",
                Bpmn.createExecutableProcess("order")
                        .startEvent("start")
                        .intermediateCatchEvent("paid")
                        .message("paid")
                        .intermediateCatchEvent("shipped")
                        .signal("shipped")
                        .userTask("review")
                        .endEvent("end")
                        .done());
        runtime = TestEngines.facade(engine).getRuntimeService();
    }

    @AfterEach
    void closeEngine() {
        engine.close();
    }

    @Test
    void startSignalCorrelateQueryWithExactValues() {
        ProcessInstance first = runtime.startProcessInstanceByKey(
                "order", "bk-1", Variables.createVariables().putValue("amount", 42));
        ProcessInstance second = runtime.startProcessInstanceByKey("order", "bk-2");

        String definitionId = engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("order")
                .singleResult()
                .getId();
        assertThat(first.getBusinessKey()).isEqualTo("bk-1");
        assertThat(first.getProcessDefinitionId()).isEqualTo(definitionId);
        assertThat(first.isEnded()).isFalse();
        assertThat(engine.getRuntimeService().getVariable(first.getId(), "amount"))
                .isEqualTo(42);
        assertThat(runtime.getActiveActivityIds(first.getId())).containsExactly("paid");

        runtime.createMessageCorrelation("paid")
                .processInstanceBusinessKey("bk-1")
                .setVariable("paid", true)
                .correlate();
        assertThat(runtime.getActiveActivityIds(first.getId())).containsExactly("shipped");
        assertThat(runtime.getActiveActivityIds(second.getId())).containsExactly("paid");

        runtime.signalEventReceived("shipped");
        assertThat(runtime.getActiveActivityIds(first.getId())).containsExactly("review");
        assertThat(runtime.getActiveActivityIds(second.getId())).containsExactly("paid");
        assertThat(runtime.getVariables(first.getId())).isEqualTo(Map.of("amount", 42, "paid", true));
        assertThat(runtime.getVariables(second.getId())).isEmpty();

        ProcessInstanceQuery query = runtime.createProcessInstanceQuery().processDefinitionKey("order");
        assertThat(query.list())
                .extracting(ProcessInstance::getId)
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(query.count()).isEqualTo(2L);
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("bk-2")
                        .singleResult()
                        .getId())
                .isEqualTo(second.getId());
        List<ProcessInstance> page = runtime.createProcessInstanceQuery()
                .processDefinitionKey("order")
                .orderByBusinessKey()
                .desc()
                .listPage(0, 1);
        assertThat(page).extracting(ProcessInstance::getBusinessKey).containsExactly("bk-2");
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("none")
                        .singleResult())
                .isNull();
    }

    @Test
    void nullArgumentsPassThrough() {
        // a null the engine accepts: no variables
        ProcessInstance started = runtime.startProcessInstanceByKey("order", (Map<String, Object>) null);
        assertThat(runtime.getVariables(started.getId())).isEmpty();
        assertThat(started.getBusinessKey()).isNull();

        // a null the engine rejects: the same message, as the foreign exception of the same name
        Throwable operaton = catchThrowable(() -> engine.getRuntimeService().getVariables(null));
        assertThat(operaton).isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class);
        Throwable foreign = catchThrowable(() -> runtime.getVariables(null));
        assertThat(foreign)
                .isInstanceOf(ProcessEngineException.class)
                .hasMessage(operaton.getMessage())
                .cause()
                .isExactlyInstanceOf(operaton.getClass())
                .hasMessage(operaton.getMessage());
        assertThat(foreign.getClass().getSimpleName())
                .isEqualTo(operaton.getClass().getSimpleName());
        assertThat(foreign.getClass().getName()).startsWith("org.finos.fluxnova.bpm.engine.");

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(null))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessage(catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey(null))
                        .getMessage());
    }

    @Test
    void unknownEngineNameReturnsNull() {
        assertThat(ProcessEngines.getProcessEngine("no-such-engine-" + UUID.randomUUID()))
                .isNull();
        // a known name returns the facade of that engine
        org.finos.fluxnova.bpm.engine.ProcessEngine known = ProcessEngines.getProcessEngine(engine.getName());
        assertThat(known).isNotNull();
        assertThat(known.getName()).isEqualTo(engine.getName());
        assertThat(known).isSameAs(TestEngines.facade(engine));
    }
}
