/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.openfeature.sdk.ImmutableStructure;
import dev.openfeature.sdk.Value;
import dev.openfeature.sdk.providers.memory.Flag;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/** The happy path: flag() routes a gateway on a real embedded engine, for every flag type. */
class FlagFunctionTest {

    private final Engines engines = new Engines();

    @AfterEach
    void close() {
        engines.close();
    }

    private static Flag<Boolean> bool(boolean value) {
        return Flag.<Boolean>builder().variant("v", value).defaultVariant("v").build();
    }

    private static <T> Flag<T> of(T value) {
        return Flag.<T>builder().variant("v", value).defaultVariant("v").build();
    }

    private String route(ProcessEngine engine, String condition) {
        return route(engine, condition, Variables.createVariables());
    }

    private String route(ProcessEngine engine, String condition, VariableMap variables) {
        Engines.deploy(engine, "route", Engines.gateway("route", condition));
        return Engines.activeTask(
                engine,
                engine.getRuntimeService()
                        .startProcessInstanceByKey("route", variables)
                        .getId());
    }

    /** JUEL has no map or list literals: an object default comes from a (transient) variable. */
    private static VariableMap transientVariable(String name, Object value) {
        return Variables.createVariables().putValueTyped(name, Variables.untypedValue(value, true));
    }

    @Test
    void booleanFlagRoutesTheGateway() {
        ProcessEngine on = engines.start(Engines.plugin(Engines.provider(Map.of("new-pricing", bool(true)))));
        ProcessEngine off = engines.start(Engines.plugin(Engines.provider(Map.of("new-pricing", bool(false)))));

        assertThat(route(on, "${flag('new-pricing', false)}")).isEqualTo("yes");
        assertThat(route(off, "${flag('new-pricing', true)}")).isEqualTo("no");
    }

    @Test
    void anUnknownFlagYieldsTheDefaultWithoutFailingTheProcess() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of())));

        assertThat(route(engine, "${flag('absent', true)}")).isEqualTo("yes");
    }

    @Test
    void stringFlagIsComparedAsText() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of("tier", of("gold")))));

        assertThat(route(engine, "${flag('tier', 'basic') == 'gold'}")).isEqualTo("yes");
    }

    @Test
    void numberFlagsWorkWithIntegerAndDecimalDefaults() {
        ProcessEngine engine =
                engines.start(Engines.plugin(Engines.provider(Map.of("limit", of(10), "rate", of(0.25)))));

        assertThat(route(engine, "${flag('limit', 0) > 5}")).isEqualTo("yes");
        assertThat(route(engine, "${flag('limit', 0) == 10}")).isEqualTo("yes");
        assertThat(route(engine, "${flag('rate', 1.0) < 0.5}")).isEqualTo("yes");
        assertThat(route(engine, "${flag('limit-absent', 3) == 3}")).isEqualTo("yes");
    }

    @Test
    void objectFlagIsAMapInTheExpression() {
        Value structure =
                new Value(new ImmutableStructure(Map.of("percent", new Value(25), "name", new Value("beta"))));
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of("rollout", of(structure)))));

        assertThat(route(
                        engine,
                        "${flag('rollout', fallback).percent == 25}",
                        transientVariable("fallback", Map.of("percent", 0))))
                .isEqualTo("yes");
        assertThat(route(
                        engine,
                        "${flag('absent', fallback).percent == 0}",
                        transientVariable("fallback", Map.of("percent", 0))))
                .isEqualTo("yes");
        assertThat(route(
                        engine,
                        "${flag('rollout', fallback).name == 'beta'}",
                        transientVariable("fallback", Map.of("percent", 0))))
                .isEqualTo("yes");
    }

    @Test
    void flagIsUsableOutsideAGatewayToo() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of("tier", of("gold")))));
        Engines.deploy(
                engine,
                "mapped",
                org.operaton.bpm.model.bpmn.Bpmn.createExecutableProcess("mapped")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .userTask("wait")
                        .operatonAssignee("${flag('tier', 'basic')}")
                        .endEvent()
                        .done());
        String id =
                engine.getRuntimeService().startProcessInstanceByKey("mapped").getId();

        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getAssignee())
                .isEqualTo("gold");
    }

    @Test
    void aBlankKeyAndAMissingDefaultFailTheCommandLoudly() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of())));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('', true)}"));
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("route"))
                .isInstanceOf(ProcessEngineException.class)
                .hasStackTraceContaining("needs a flag key");

        Engines.deploy(engine, "nodefault", Engines.gateway("nodefault", "${flag('k', null)}"));
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("nodefault"))
                .isInstanceOf(ProcessEngineException.class)
                .hasStackTraceContaining("needs a default value");
    }

    @Test
    void aLongDefaultOutsideTheIntegerRangeIsRefused() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of())));
        Engines.deploy(engine, "big", Engines.gateway("big", "${flag('k', 5000000000) > 1}"));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("big"))
                .hasStackTraceContaining("32-bit");
    }

    /** Both ends of the 32-bit range are legal defaults, one past either end is refused. */
    @Test
    void the32BitBoundariesOfAnIntegerDefaultAreExact() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of())));

        assertThat(route(engine, "${flag('k', 2147483647) == 2147483647}")).isEqualTo("yes");
        assertThat(route(engine, "${flag('k', -2147483648) == -2147483648}")).isEqualTo("yes");
        assertThatThrownBy(() -> route(engine, "${flag('k', 2147483648) > 1}")).hasStackTraceContaining("32-bit");
        assertThatThrownBy(() -> route(engine, "${flag('k', -2147483649) < 1}")).hasStackTraceContaining("32-bit");
    }

    @Test
    void anUnsupportedVariableTypeInTheContextFailsLoudly() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of("f", bool(true))), "payload"));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('f', false)}"));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "route", Variables.createVariables().putValue("payload", new StringBuilder("x"))))
                .hasStackTraceContaining("process variable 'payload'")
                .hasStackTraceContaining("cannot carry");
    }

    @Test
    void listDefaultsAreObjectFlags() {
        Value list = new Value(List.of(new Value("a")));
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of("l", of(list)))));

        assertThat(route(
                        engine,
                        "${flag('l', fallback).size() == 1 && flag('l', fallback).get(0) == 'a'}",
                        transientVariable("fallback", List.of("z"))))
                .isEqualTo("yes");
    }
}
