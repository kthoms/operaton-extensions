/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.holunda.camunda.bpm.data.CamundaBpmData;
import io.holunda.camunda.bpm.data.adapter.VariableNotFoundException;
import io.holunda.camunda.bpm.data.adapter.WrongVariableTypeException;
import io.holunda.camunda.bpm.data.factory.VariableFactory;
import io.holunda.camunda.bpm.data.guard.CamundaBpmDataGuards;
import io.holunda.camunda.bpm.data.guard.integration.DefaultGuardExecutionListener;
import io.holunda.camunda.bpm.data.guard.integration.GuardViolationException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The released Camunda 7 bpm-data extension (camunda-bpm-data) on an Operaton engine: typed variable factories over
 * the Camunda 7 {@code RuntimeService}, and a guard listener wired as a delegate-expression execution listener.
 */
class BpmDataVerificationTest {

    private static final VariableFactory<String> ORDER_ID = CamundaBpmData.stringVariable("orderId");
    private static final VariableFactory<Integer> QUANTITY = CamundaBpmData.intVariable("quantity");
    private static final VariableFactory<Date> PLACED_AT = CamundaBpmData.dateVariable("placedAt");
    private static final VariableFactory<List<String>> TAGS = CamundaBpmData.listVariable("tags", String.class);
    private static final VariableFactory<Map<String, Integer>> STOCK =
            CamundaBpmData.mapVariable("stock", String.class, Integer.class);

    private ProcessEngine engine;

    @BeforeEach
    void startEngine() {
        // the README's wiring: the guard is a bean the BPMN refers to with delegateExpression
        DefaultGuardExecutionListener guard =
                new DefaultGuardExecutionListener(List.of(CamundaBpmDataGuards.exists(ORDER_ID)), true);
        engine = DataEngines.start("bpm-data", Map.of("orderGuard", guard), null);
        DataEngines.deploy(engine, "guarded.bpmn", DataEngines.bpmn("""
                <process id="guarded" isExecutable="true">
                  <extensionElements>
                    <camunda:executionListener event="start" delegateExpression="${orderGuard}"/>
                  </extensionElements>
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                  <userTask id="wait"/>
                  <sequenceFlow id="f2" sourceRef="wait" targetRef="end"/>
                  <endEvent id="end"/>
                </process>
                """));
    }

    @AfterEach
    void closeEngine() {
        engine.close();
    }

    @Test
    void guardListenerRejectsMissingVariable() {
        // the extension's own exception extends the Camunda 7 engine exception: it reaches Operaton's engine as
        // Operaton's ProcessEngineException with the extension's exception as its cause
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("guarded"))
                .isExactlyInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("orderId")
                .cause()
                .isExactlyInstanceOf(GuardViolationException.class)
                .hasMessageContaining("Expecting variable 'orderId' to be set, but it was not found.");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the rejected start left no instance")
                .isZero();

        ProcessInstance accepted =
                engine.getRuntimeService().startProcessInstanceByKey("guarded", Map.of("orderId", "A-1"));
        assertThat(accepted.isEnded()).isFalse();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(1);
    }

    @Test
    void processVariableFactoryReadsAndWrites() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("guarded", Map.of("orderId", "A-1"));
        String id = instance.getId();
        org.camunda.bpm.engine.RuntimeService runtime =
                DataEngines.foreign(engine).getRuntimeService();

        // reading what Operaton set
        assertThat(ORDER_ID.from(runtime, id).get()).isEqualTo("A-1");
        assertThat(QUANTITY.from(runtime, id).getOptional()).isEqualTo(Optional.empty());
        assertThat(QUANTITY.from(runtime, id).getOrNull()).isNull();
        assertThat(QUANTITY.from(runtime, id).getOrDefault(7)).isEqualTo(7);
        assertThatThrownBy(() -> QUANTITY.from(runtime, id).get()).isInstanceOf(VariableNotFoundException.class);

        // writing through the factory is visible in Operaton, with the exact value and type
        Date placedAt = new Date(1_700_000_000_000L);
        ORDER_ID.on(runtime, id).set("A-2");
        QUANTITY.on(runtime, id).set(3);
        PLACED_AT.on(runtime, id).set(placedAt);
        TAGS.on(runtime, id).set(List.of("rush", "gift"));
        STOCK.on(runtime, id).set(Map.of("apple", 5));
        assertThat(engine.getRuntimeService().getVariable(id, "orderId")).isEqualTo("A-2");
        assertThat(engine.getRuntimeService().getVariable(id, "quantity")).isEqualTo(3);
        assertThat(engine.getRuntimeService().getVariable(id, "placedAt")).isEqualTo(placedAt);

        // reading it back through the factories, lists and maps included
        assertThat(ORDER_ID.from(runtime, id).get()).isEqualTo("A-2");
        assertThat(QUANTITY.from(runtime, id).get()).isEqualTo(3);
        assertThat(PLACED_AT.from(runtime, id).get()).isEqualTo(placedAt);
        assertThat(TAGS.from(runtime, id).get()).containsExactly("rush", "gift");
        assertThat(STOCK.from(runtime, id).get()).containsExactly(Map.entry("apple", 5));

        // update, then remove
        QUANTITY.on(runtime, id).update(quantity -> quantity + 1);
        assertThat(engine.getRuntimeService().getVariable(id, "quantity")).isEqualTo(4);
        QUANTITY.on(runtime, id).remove();
        assertThat(engine.getRuntimeService().getVariable(id, "quantity")).isNull();
    }

    @Test
    void guardListenerRejectsWrongType() {
        // a guard on the type: an integer variable holding a string. The foreign exception names the expected type and
        // the offending value
        DefaultGuardExecutionListener typed =
                new DefaultGuardExecutionListener(List.of(CamundaBpmDataGuards.exists(QUANTITY)), true);
        ProcessEngine typedEngine = DataEngines.start("bpm-data-typed", Map.of("quantityGuard", typed), null);
        try {
            DataEngines.deploy(typedEngine, "typed.bpmn", DataEngines.bpmn("""
                    <process id="typed" isExecutable="true">
                      <extensionElements>
                        <camunda:executionListener event="start" delegateExpression="${quantityGuard}"/>
                      </extensionElements>
                      <startEvent id="start"/>
                      <sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                      <userTask id="wait"/>
                    </process>
                    """));

            assertThatThrownBy(() -> typedEngine
                            .getRuntimeService()
                            .startProcessInstanceByKey("typed", Map.of("quantity", "three")))
                    // the extension's own exception is no engine exception: it crosses the bridge unchanged. Its
                    // message names the expected type and the offending value
                    .isExactlyInstanceOf(WrongVariableTypeException.class)
                    .hasMessage("Error reading quantity: Couldn't read value of class java.lang.Integer from three");
            assertThat(typedEngine
                            .getRuntimeService()
                            .createProcessInstanceQuery()
                            .count())
                    .as("the rejected start left no instance")
                    .isZero();
        } finally {
            typedEngine.close();
        }
    }
}
