/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.internal.DelegateSwapParseListener;
import io.github.kthoms.operaton.plugin.fluxnovabridge.internal.DelegateSwapTransformListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import reference.CallbackRecordingPlugin;
import reference.LabelCaseExecutionListener;
import reference.LabelTaskListener;
import reference.ListReplacingPlugin;
import reference.ParseRecordingPlugin;
import reference.PreInitFailingPlugin;
import reference.Recorder;
import reference.ReferencePlugin;

/** The plugin runs Fluxnova 7 plugins in Operaton's lifecycle, with the Fluxnova 7 view of the configuration. */
class FluxnovaBridgePluginTest {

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

    private static FluxnovaBridgePlugin bridge(org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin... plugins) {
        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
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
     * A Fluxnova 7 parse listener sees the deployment: each callback gets the parsed element (tag, attributes, children,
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

    /**
     * Every BPMN parse and CMMN transform callback crosses the bridge with its arguments converted (the class guard is
     * {@code CallbackTypesMappedTest}; this is the run against the engine): a no-op Fluxnova 7 parse and transform
     * listener and a recording one are installed, one deployment reaches every callback, and the process and the
     * case then run.
     */
    @Test
    void everyParseAndTransformCallbackCrosses() throws Exception {
        CallbackRecordingPlugin plugin = new CallbackRecordingPlugin();
        ProcessEngine engine = build(BridgeEngines.configuration("callbacks", bridge(plugin), Map.of()));

        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("callbacks/catalog.bpmn")
                .addClasspathResource("callbacks/catalog.cmmn")
                .deploy();

        // parseCompensateEventDefinition is declared but never called, by Fluxnova 7.24's BpmnParse as by Operaton's
        java.util.Set<String> bpmnCallbacks =
                callbackNames(org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener.class);
        bpmnCallbacks.remove("parseCompensateEventDefinition");
        assertThat(plugin.bpmnCallbacks()).isEqualTo(bpmnCallbacks);
        // transformEventListener is declared but never reached: no event listener item handler is registered, in
        // Fluxnova 7.24's DefaultCmmnElementHandlerRegistry as in Operaton's, so an event listener plan item is skipped
        java.util.Set<String> cmmnCallbacks =
                callbackNames(org.finos.fluxnova.bpm.engine.impl.cmmn.transformer.CmmnTransformListener.class);
        cmmnCallbacks.remove("transformEventListener");
        assertThat(plugin.cmmnCallbacks()).isEqualTo(cmmnCallbacks);
        // a plan model without an id crosses by its place in the document; the recorder is registered before and
        // after the engine's own listeners, so each plan model is seen twice
        assertThat(plugin.casePlanModels())
                .containsExactlyInAnyOrder(
                        "Claim plan id=claimPlan in claim",
                        "Claim plan id=claimPlan in claim",
                        "Plan without an id id=null in unnamedPlan",
                        "Plan without an id id=null in unnamedPlan");

        // the process and the case run exactly as on an engine without the bridge
        ProcessEngine plain = build(BridgeEngines.configuration("callbacksPlain", null, Map.of()));
        plain.getRepositoryService()
                .createDeployment()
                .addClasspathResource("callbacks/catalog.bpmn")
                .addClasspathResource("callbacks/catalog.cmmn")
                .deploy();
        Map<String, String> bridged = runCatalog(engine);
        assertThat(bridged).isEqualTo(runCatalog(plain));
        // the states the engine's history records (the same without the bridge, asserted above)
        assertThat(bridged)
                .isEqualTo(Map.ofEntries(
                        Map.entry("process task", "approve"),
                        Map.entry("process ended", "true"),
                        Map.entry("process scripted", "done"),
                        Map.entry("case task", "Check the claim"),
                        Map.entry("case caseItem", "terminated"),
                        Map.entry("case checkItem", "terminated"),
                        Map.entry("case checkedItem", "terminated"),
                        Map.entry("case decisionItem", "terminated"),
                        Map.entry("case inspectItem", "completed"),
                        Map.entry("case processItem", "terminated"),
                        Map.entry("case reviewItem", "terminated"),
                        Map.entry("case reviewTaskItem", "terminated")));
    }

    /**
     * Runs the callback catalog: the process through the automatic activities and the call activity to the user task,
     * then every catch event in turn to the script task and the end; the case from the check to the milestone, whose
     * sentry exits the review stage. Returns what happened: the process's end and result, each case activity's state.
     */
    private static Map<String, String> runCatalog(ProcessEngine engine) {
        Map<String, String> outcome = new java.util.TreeMap<>();
        var runtime = engine.getRuntimeService();
        var taskService = engine.getTaskService();
        String processInstanceId = runtime.startProcessInstanceByKey("catalog").getId();
        org.operaton.bpm.engine.task.Task approve = taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        outcome.put("process task", approve.getTaskDefinitionKey());
        taskService.complete(approve.getId());
        runtime.signal(runtime.createExecutionQuery()
                .activityId("receive")
                .singleResult()
                .getId());
        runtime.correlateMessage("paid");
        runtime.signalEventReceived("shipped");
        runtime.setVariable(processInstanceId, "go", true);
        outcome.put(
                "process ended",
                String.valueOf(runtime.createProcessInstanceQuery()
                                .processInstanceId(processInstanceId)
                                .count()
                        == 0));
        outcome.put(
                "process scripted",
                String.valueOf(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .variableName("scripted")
                        .singleResult()
                        .getValue()));

        String caseInstanceId =
                engine.getCaseService().createCaseInstanceByKey("claim").getId();
        org.operaton.bpm.engine.task.Task check = taskService
                .createTaskQuery()
                .caseInstanceId(caseInstanceId)
                .taskDefinitionKey("checkItem")
                .singleResult();
        outcome.put("case task", check.getName());
        taskService.complete(check.getId());
        caseActivityStates(engine, caseInstanceId).forEach((activity, state) -> outcome.put("case " + activity, state));
        return outcome;
    }

    private static Map<String, String> caseActivityStates(ProcessEngine engine, String caseInstanceId) {
        Map<String, String> states = new java.util.TreeMap<>();
        for (org.operaton.bpm.engine.history.HistoricCaseActivityInstance instance : engine.getHistoryService()
                .createHistoricCaseActivityInstanceQuery()
                .caseInstanceId(caseInstanceId)
                .list()) {
            String state = instance.isCompleted()
                    ? "completed"
                    : instance.isTerminated()
                            ? "terminated"
                            : instance.isActive()
                                    ? "active"
                                    : instance.isEnabled()
                                            ? "enabled"
                                            : instance.isAvailable()
                                                    ? "available"
                                                    : instance.isDisabled() ? "disabled" : "other";
            states.put(instance.getCaseActivityId(), state);
        }
        return states;
    }

    private static java.util.Set<String> callbackNames(Class<?> listener) {
        java.util.Set<String> names = new java.util.TreeSet<>();
        for (java.lang.reflect.Method method : listener.getMethods()) {
            names.add(method.getName());
        }
        return names;
    }

    @Test
    void adminGroupsWriteThrough() {
        ReferencePlugin plugin = new ReferencePlugin();
        ProcessEngine engine = build(BridgeEngines.configuration("admins", bridge(plugin), Map.of()));

        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(cfg.getAdminGroups()).contains("bridge-admins");
        org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl facade =
                org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(cfg);
        facade.getAdminGroups().add("late-admins");
        assertThat(cfg.getAdminGroups()).contains("bridge-admins", "late-admins");
        assertThat(facade).isSameAs(org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(cfg));
    }

    @Test
    void samePluginInListTwiceRunsOnce() {
        ReferencePlugin plugin = new ReferencePlugin();
        FluxnovaBridgePlugin bridge = bridge(plugin, plugin);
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
        String field = "<fluxnova:field name=\"label\" stringValue=\"x\"/>";
        BridgeEngines.deploy(engine, "two.bpmn", BridgeEngines.bpmn("""
                <process id="two" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <userTask id="work">
                    <extensionElements>
                      <fluxnova:taskListener event="create" delegateExpression="${labelTaskListener}">%s</fluxnova:taskListener>
                    </extensionElements>
                  </userTask>
                </process>
                """.formatted(field)));
        BridgeEngines.deploy(
                engine,
                "two.cmmn",
                BridgeEngines.cmmnWithHumanTask(
                        "twoCase",
                        "<fluxnova:caseExecutionListener event=\"create\" delegateExpression=\"${labelCaseListener}\">"
                                + field + "</fluxnova:caseExecutionListener>"));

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
                  <serviceTask id="work" fluxnova:class="reference.GreetingDelegate"/>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="wait"/>
                  <userTask id="wait"/>
                </process>
                """));
        BridgeEngines.deploy(
                engine,
                "audit.cmmn",
                BridgeEngines.cmmnWithHumanTask(
                        "auditCase",
                        "<fluxnova:caseExecutionListener event=\"create\" class=\"reference.CaseAuditListener\"/>"));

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
        org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin composite =
                new org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin(first);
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
                .hasCauseInstanceOf(org.finos.fluxnova.bpm.engine.ProcessEngineException.class);
    }
}
