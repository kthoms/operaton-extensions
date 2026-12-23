/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.internal.DelegateSwapParseListener;
import io.github.kthoms.operaton.plugin.cibsevenbridge.internal.DelegateSwapTransformListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import reference.LabelCaseExecutionListener;
import reference.LabelTaskListener;
import reference.ListReplacingPlugin;
import reference.ParseRecordingPlugin;
import reference.PreInitFailingPlugin;
import reference.Recorder;
import reference.ReferencePlugin;

/** The plugin runs CIB seven plugins in Operaton's lifecycle, with the CIB seven view of the configuration. */
class CibsevenBridgePluginTest {

    private final List<ProcessEngine> engines = new ArrayList<>();

    @BeforeEach
    void clearRecorder() {
        Recorder.clear();
    }

    @AfterEach
    void closeEngines() {
        engines.forEach(ProcessEngine::close);
    }

    private ProcessEngine build(StandaloneInMemProcessEngineConfiguration cfg) {
        ProcessEngine engine = cfg.buildProcessEngine();
        engines.add(engine);
        return engine;
    }

    private static CibsevenBridgePlugin bridge(org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin... plugins) {
        CibsevenBridgePlugin bridge = new CibsevenBridgePlugin();
        bridge.setForeignPlugins(List.of(plugins));
        return bridge;
    }

    @Test
    void foreignPluginLifecycleOrder() {
        ReferencePlugin plugin = new ReferencePlugin();
        StandaloneInMemProcessEngineConfiguration cfg =
                BridgeEngines.configuration("lifecycle", bridge(plugin), Map.of());
        ProcessEngine engine = build(cfg);

        String name = engine.getName();
        assertThat(plugin.lifecycle())
                .containsExactly("preInit:" + name, "postInit:" + name, "postProcessEngineBuild:" + name);
    }

    /**
     * A CIB seven parse listener sees the deployment: each callback gets the parsed element (tag, attributes, children,
     * text) and the activity, sequence flow or process definition, and a listener it adds to an activity or a sequence
     * flow runs in the process.
     */
    @Test
    void foreignParseListenerSeesDeployment() {
        ProcessEngine engine = build(BridgeEngines.configuration(
                "parse-listener", bridge(new ReferencePlugin(true), new ParseRecordingPlugin()), Map.of()));
        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(cfg.getCustomPreBPMNParseListeners()).hasSize(1);

        engine.getRepositoryService()
                .createDeployment()
                .addString("review.bpmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     targetNamespace="http://operaton.org/test">
                          <process id="review" name="Review" isExecutable="true">
                            <startEvent id="submitted"/>
                            <sequenceFlow id="toReview" sourceRef="submitted" targetRef="reviewTask"/>
                            <userTask id="reviewTask" name="Review the request">
                              <documentation>check the amount</documentation>
                            </userTask>
                            <sequenceFlow id="toDone" sourceRef="reviewTask" targetRef="done"/>
                            <endEvent id="done"/>
                          </process>
                        </definitions>
                        """)
                .deploy();

        assertThat(Recorder.events())
                .containsExactly(
                        "startEvent id=submitted activity=submitted",
                        "userTask id=reviewTask activity=reviewTask name=Review the request"
                                + " children=[documentation=check the amount] userTaskBehavior=true",
                        "endEvent id=done activity=done userTaskBehavior=false",
                        "sequenceFlow id=toReview submitted->reviewTask",
                        "sequenceFlow id=toDone reviewTask->done",
                        "parsed:review",
                        "process process id=review name=Review key=review");

        Recorder.clear();
        String processInstanceId =
                engine.getRuntimeService().startProcessInstanceByKey("review").getId();
        assertThat(Recorder.events()).containsExactly("taken toReview", "started reviewTask");
        Recorder.clear();
        engine.getTaskService()
                .complete(
                        engine.getTaskService().createTaskQuery().singleResult().getId());
        assertThat(Recorder.events()).containsExactly("taken toDone");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .count())
                .isZero();
    }

    @Test
    void adminGroupsWriteThrough() {
        ReferencePlugin plugin = new ReferencePlugin();
        ProcessEngine engine = build(BridgeEngines.configuration("admins", bridge(plugin), Map.of()));

        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(cfg.getAdminGroups()).contains("bridge-admins");
        org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl facade =
                org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(cfg);
        facade.getAdminGroups().add("late-admins");
        assertThat(cfg.getAdminGroups()).contains("bridge-admins", "late-admins");
        assertThat(facade).isSameAs(org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(cfg));
    }

    @Test
    void samePluginInListTwiceRunsOnce() {
        ReferencePlugin plugin = new ReferencePlugin();
        CibsevenBridgePlugin bridge = bridge(plugin, plugin);
        assertThat(bridge.getForeignPlugins()).containsExactly(plugin);

        ProcessEngine engine = build(BridgeEngines.configuration("twice", bridge, Map.of()));

        String name = engine.getName();
        assertThat(plugin.lifecycle())
                .containsExactly("preInit:" + name, "postInit:" + name, "postProcessEngineBuild:" + name);
        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(cfg.getAdminGroups()).containsOnlyOnce("bridge-admins");
    }

    @Test
    void twoBridgeInstancesOnOneEngineSwapOnceAndRunEachPluginOnce() {
        ReferencePlugin shared = new ReferencePlugin();
        ReferencePlugin onlySecond = new ReferencePlugin();
        StandaloneInMemProcessEngineConfiguration cfg = BridgeEngines.configuration(
                "two-bridges",
                bridge(shared),
                Map.of(
                        "labelTaskListener",
                        new LabelTaskListener(),
                        "labelCaseListener",
                        new LabelCaseExecutionListener()));
        cfg.getProcessEnginePlugins().add(bridge(shared, onlySecond));
        ProcessEngine engine = build(cfg);
        String field = "<camunda:field name=\"label\" stringValue=\"x\"/>";
        BridgeEngines.deploy(engine, "two.bpmn", BridgeEngines.bpmn("""
                <process id="two" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <userTask id="work">
                    <extensionElements>
                      <camunda:taskListener event="create" delegateExpression="${labelTaskListener}">%s</camunda:taskListener>
                    </extensionElements>
                  </userTask>
                </process>
                """.formatted(field)));
        BridgeEngines.deploy(
                engine,
                "two.cmmn",
                BridgeEngines.cmmnWithHumanTask(
                        "twoCase",
                        "<camunda:caseExecutionListener event=\"create\" delegateExpression=\"${labelCaseListener}\">"
                                + field + "</camunda:caseExecutionListener>"));

        engine.getRuntimeService().startProcessInstanceByKey("two");
        engine.getCaseService().createCaseInstanceByKey("twoCase");

        assertThat(Recorder.events()).containsExactly("task:x", "case:x");
        String name = engine.getName();
        List<String> once = List.of("preInit:" + name, "postInit:" + name, "postProcessEngineBuild:" + name);
        assertThat(shared.lifecycle()).isEqualTo(once);
        assertThat(onlySecond.lifecycle()).isEqualTo(once);
        ProcessEngineConfigurationImpl operaton =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(operaton.getCustomPostBPMNParseListeners())
                .filteredOn(DelegateSwapParseListener.class::isInstance)
                .hasSize(1);
        assertThat(operaton.getCustomPostCmmnTransformListeners())
                .filteredOn(DelegateSwapTransformListener.class::isInstance)
                .hasSize(1);
    }

    @Test
    void foreignPluginReplacingListenerListsKeepsTheSwap() {
        ProcessEngine engine =
                build(BridgeEngines.configuration("replacing", bridge(new ListReplacingPlugin()), Map.of()));
        BridgeEngines.deploy(engine, "greet.bpmn", BridgeEngines.bpmn("""
                <process id="greet" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" camunda:class="reference.GreetingDelegate"/>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="wait"/>
                  <userTask id="wait"/>
                </process>
                """));
        BridgeEngines.deploy(
                engine,
                "audit.cmmn",
                BridgeEngines.cmmnWithHumanTask(
                        "auditCase",
                        "<camunda:caseExecutionListener event=\"create\" class=\"reference.CaseAuditListener\"/>"));

        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("greet", Map.of("name", "Ada"))
                .getId();
        engine.getCaseService().createCaseInstanceByKey("auditCase");

        assertThat(engine.getRuntimeService().getVariable(id, "greeting")).isEqualTo("Hello Ada");
        assertThat(Recorder.events()).containsExactly("create:PI_review");
        ProcessEngineConfigurationImpl operaton =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(operaton.getCustomPostBPMNParseListeners())
                .filteredOn(DelegateSwapParseListener.class::isInstance)
                .hasSize(1);
        assertThat(operaton.getCustomPostCmmnTransformListeners())
                .filteredOn(DelegateSwapTransformListener.class::isInstance)
                .hasSize(1);
    }

    @Test
    void compositePluginRunsItsLiveList() {
        ReferencePlugin first = new ReferencePlugin();
        ReferencePlugin added = new ReferencePlugin();
        org.cibseven.bpm.engine.impl.cfg.CompositeProcessEnginePlugin composite =
                new org.cibseven.bpm.engine.impl.cfg.CompositeProcessEnginePlugin(first);
        composite.getPlugins().add(added);

        ProcessEngine engine = build(BridgeEngines.configuration("composite", bridge(composite), Map.of()));

        String name = engine.getName();
        List<String> once = List.of("preInit:" + name, "postInit:" + name, "postProcessEngineBuild:" + name);
        assertThat(first.lifecycle()).isEqualTo(once);
        assertThat(added.lifecycle()).isEqualTo(once);
        assertThat(composite.toString()).isEqualTo("CompositeProcessEnginePlugin[ReferencePlugin, ReferencePlugin]");
    }

    @Test
    void foreignPluginThrowsInPreInitFailsEngineStartup() {
        StandaloneInMemProcessEngineConfiguration cfg =
                BridgeEngines.configuration("refused", bridge(new PreInitFailingPlugin()), Map.of());

        assertThatThrownBy(cfg::buildProcessEngine)
                .isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .hasMessage("reference plugin refuses engine " + cfg.getProcessEngineName())
                .hasCauseInstanceOf(org.cibseven.bpm.engine.ProcessEngineException.class);
    }
}
