/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.DelegateTask;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.delegate.TaskListener;
import org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior;
import org.operaton.bpm.engine.impl.pvm.delegate.ActivityExecution;
import org.operaton.bpm.engine.runtime.CaseExecution;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import reference.BoxedCountGuard;
import reference.CountGuard;
import reference.GreetingDelegate;
import reference.Guard;
import reference.LabelCaseExecutionListener;
import reference.LabelCaseVariableListener;
import reference.LabelDelegate;
import reference.LabelExecutionListener;
import reference.LabelTaskListener;
import reference.MappingDelegate;
import reference.OptimisticLockingDelegate;
import reference.OverloadedCountGuard;
import reference.Recorder;
import reference.ThrowOnSecondDelegate;

/**
 * Camunda 7 delegates, listeners, variable mappings and method expressions in Operaton processes and cases, on a real
 * engine with the bridge plugin; Operaton's own delegates in the same engine behave as without it.
 */
class DelegateAdaptersTest {

    private static ProcessEngine engine;
    private static RuntimeService runtime;
    private static TaskService tasks;
    private static ManagementService management;

    @BeforeAll
    static void startEngine() {
        engine = BridgeEngines.withBridge("delegates", beans());
        runtime = engine.getRuntimeService();
        tasks = engine.getTaskService();
        management = engine.getManagementService();
    }

    @AfterAll
    static void closeEngine() {
        engine.close();
    }

    @BeforeEach
    void clearRecorder() {
        Recorder.clear();
        OptimisticLockingDelegate.RUNS.set(0);
        ThrowOnSecondDelegate.SECOND_INSTANCE_ATTEMPTS.set(0);
    }

    private static Map<Object, Object> beans() {
        Map<Object, Object> beans = new HashMap<>();
        beans.put("greeter", new GreetingDelegate());
        beans.put("guard", new Guard());
        beans.put("mapper", new MappingDelegate());
        beans.put("countGuard", new CountGuard());
        beans.put("boxedCountGuard", new BoxedCountGuard());
        beans.put("overloadedCountGuard", new OverloadedCountGuard());
        beans.put("labelExecutionListener", new LabelExecutionListener());
        beans.put("labelTaskListener", new LabelTaskListener());
        beans.put("labelCaseExecutionListener", new LabelCaseExecutionListener());
        beans.put("labelCaseVariableListener", new LabelCaseVariableListener());
        beans.put("labelDelegate", new LabelDelegate());
        beans.put("plainDelegate", new reference.PlainOperatonDelegate());
        beans.put("plainCaseListener", new reference.PlainOperatonCaseListener());
        return beans;
    }

    private static void deploy(String resource, String processXml) {
        BridgeEngines.deploy(engine, resource, BridgeEngines.bpmn(processXml));
    }

    /** A process: start, the given element(s) with id {@code work} (flows to {@code wait}), user task {@code wait}. */
    private static String around(String key, String work) {
        return """
                <process id="%s" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="toWork" sourceRef="start" targetRef="work"/>
                  %s
                  <sequenceFlow id="toWait" sourceRef="work" targetRef="wait"/>
                  <userTask id="wait"/>
                  <sequenceFlow id="toEnd" sourceRef="wait" targetRef="end"/>
                  <endEvent id="end"/>
                </process>
                """.formatted(key, work);
    }

    private static String startWithName(String key) {
        return runtime.startProcessInstanceByKey(key, Map.of("name", "Ada")).getId();
    }

    private static List<String> activeActivities(String processInstanceId) {
        return runtime.getActiveActivityIds(processInstanceId);
    }

    @Test
    void classDelegateRuns() {
        deploy(
                "class.bpmn",
                around("classDelegate", "<serviceTask id=\"work\" camunda:class=\"reference.GreetingDelegate\"/>"));

        String id = startWithName("classDelegate");

        assertThat(runtime.getVariable(id, "greeting")).isEqualTo("Hello Ada");
        assertThat(activeActivities(id)).containsExactly("wait");
    }

    /** Round 1 boundary contract: a {@code camunda:class} delegate of the {@code org.camunda} types is swapped in. */
    @Test
    void camundaTypedDelegateIsSwapped() {
        deploy(
                "typed.bpmn",
                around("camundaTyped", "<serviceTask id=\"work\" camunda:class=\"reference.DoneDelegate\"/>"));

        String id = runtime.startProcessInstanceByKey("camundaTyped").getId();

        assertThat(runtime.getVariable(id, "done")).isEqualTo(true);
        assertThat(activeActivities(id)).containsExactly("wait");
    }

    @Test
    void fieldInjectionReachesForeignDelegate() {
        deploy("field.bpmn", around("fieldInjection", """
                <serviceTask id="work" camunda:class="reference.GreetingDelegate">
                  <extensionElements>
                    <camunda:field name="greetingPrefix" stringValue="Hi"/>
                  </extensionElements>
                </serviceTask>
                """));

        String id = startWithName("fieldInjection");

        assertThat(runtime.getVariable(id, "greeting")).isEqualTo("Hi Ada");
    }

    @Test
    void delegateExpressionRuns() {
        deploy("expression.bpmn", around("delegateExpression", """
                <serviceTask id="work" camunda:delegateExpression="${greeter}">
                  <extensionElements>
                    <camunda:field name="greetingPrefix">
                      <camunda:expression>${'Hey'}</camunda:expression>
                    </camunda:field>
                  </extensionElements>
                </serviceTask>
                """));
        deploy(
                "expression-plain.bpmn",
                around(
                        "delegateExpressionPlain",
                        "<serviceTask id=\"work\" camunda:delegateExpression=\"${greeter}\"/>"));

        String withField = startWithName("delegateExpression");
        assertThat(runtime.getVariable(withField, "greeting")).isEqualTo("Hey Ada");
        // the shared bean keeps the field of its last injection, exactly as with Operaton's own delegate expressions
        String plain = startWithName("delegateExpressionPlain");
        assertThat(runtime.getVariable(plain, "greeting")).isEqualTo("Hey Ada");
    }

    @Test
    void operatonDelegateExpressionKeepsItsStringAndExpressionFields() {
        deploy("plain.bpmn", around("plainFields", """
                <serviceTask id="work" camunda:delegateExpression="${plainDelegate}">
                  <extensionElements>
                    <camunda:field name="fixed" stringValue="S"/>
                    <camunda:field name="computed">
                      <camunda:expression>${name}</camunda:expression>
                    </camunda:field>
                  </extensionElements>
                </serviceTask>
                """));

        String id = startWithName("plainFields");

        assertThat(runtime.getVariable(id, "plain")).isEqualTo("S/Ada");
    }

    @Test
    void operatonCaseListenerDelegateExpressionKeepsItsStringAndExpressionFields() {
        runCase("plainCase", """
                <camunda:caseExecutionListener event="create" delegateExpression="${plainCaseListener}">
                  <camunda:field name="fixed" stringValue="S"/>
                  <camunda:field name="computed"><camunda:expression>${'E'}</camunda:expression></camunda:field>
                </camunda:caseExecutionListener>
                """);

        assertThat(Recorder.events()).containsExactly("plain:S/E");
    }

    @Test
    void executionAndTaskListenersRun() {
        deploy("listeners.bpmn", """
                <process id="listeners" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="task1"/>
                  <userTask id="task1">
                    <extensionElements>
                      <camunda:executionListener event="start" class="reference.AuditListener"/>
                      <camunda:executionListener event="end" class="reference.AuditListener"/>
                      <camunda:taskListener event="create" class="reference.AssignListener"/>
                    </extensionElements>
                  </userTask>
                  <sequenceFlow id="f2" sourceRef="task1" targetRef="end"/>
                  <endEvent id="end"/>
                </process>
                """);

        String id = runtime.startProcessInstanceByKey("listeners").getId();
        Task task = tasks.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getAssignee()).isEqualTo("ada");
        tasks.complete(task.getId());

        assertThat(Recorder.events()).containsExactly("start:task1", "end:task1");
    }

    @Test
    void operatonDelegatesUnaffected() {
        deploy("mixed.bpmn", """
                <process id="mixed" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="operaton"/>
                  <serviceTask id="operaton" camunda:class="%s"/>
                  <sequenceFlow id="f2" sourceRef="operaton" targetRef="foreign"/>
                  <serviceTask id="foreign" camunda:class="reference.GreetingDelegate"/>
                  <sequenceFlow id="f3" sourceRef="foreign" targetRef="wait"/>
                  <userTask id="wait"/>
                </process>
                """.formatted(OperatonMarkerDelegate.class.getName()));

        String id = startWithName("mixed");

        assertThat(runtime.getVariable(id, "operatonRan")).isEqualTo(true);
        assertThat(runtime.getVariable(id, "greeting")).isEqualTo("Hello Ada");
    }

    @Test
    void foreignBpmnErrorTriggersBoundaryEvent() {
        deploy("error.bpmn", """
                <process id="bpmnError" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" camunda:class="reference.ThrowingDelegate"/>
                  <boundaryEvent id="onError" attachedToRef="work">
                    <errorEventDefinition errorRef="E1"/>
                  </boundaryEvent>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                  <endEvent id="end"/>
                  <sequenceFlow id="f3" sourceRef="onError" targetRef="errorEnd"/>
                  <endEvent id="errorEnd"/>
                </process>
                """);

        String id = runtime.startProcessInstanceByKey("bpmnError").getId();

        assertThat(runtime.createProcessInstanceQuery().processInstanceId(id).count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(id)
                        .activityId("errorEnd")
                        .count())
                .isEqualTo(1);
        assertThat(engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(id)
                        .activityId("end")
                        .count())
                .isZero();
        assertThat(runtime.createIncidentQuery().processInstanceId(id).count()).isZero();
    }

    @Test
    void foreignRuntimeExceptionCreatesIncidentWithOriginalMessage() {
        deploy(
                "failing.bpmn",
                around(
                        "failing",
                        "<serviceTask id=\"work\" camunda:asyncBefore=\"true\""
                                + " camunda:class=\"reference.FailingDelegate\"/>"));
        String id = runtime.startProcessInstanceByKey("failing").getId();
        Job job = management.createJobQuery().processInstanceId(id).singleResult();
        management.setJobRetries(job.getId(), 1);

        Throwable thrown = catchThrowable(() -> management.executeJob(job.getId()));

        assertThat(thrown).isInstanceOf(IllegalStateException.class).hasMessage("boom");
        assertThat(runtime.createIncidentQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getIncidentMessage())
                .isEqualTo("boom");
        String stacktrace = management.getJobExceptionStacktrace(job.getId());
        assertThat(stacktrace).startsWith("java.lang.IllegalStateException: boom");
        String firstFrame = stacktrace
                .lines()
                .filter(line -> line.trim().startsWith("at "))
                .findFirst()
                .orElseThrow();
        assertThat(firstFrame).contains("reference.FailingDelegate.execute(");
    }

    @Test
    void checkedExceptionFromForeignDelegatePropagatesUnchanged() {
        deploy(
                "checked.bpmn",
                around("checkedForeign", "<serviceTask id=\"work\" camunda:class=\"reference.CheckedDelegate\"/>"));
        deploy(
                "checked-operaton.bpmn",
                around(
                        "checkedOperaton",
                        "<serviceTask id=\"work\" camunda:class=\"" + OperatonCheckedDelegate.class.getName()
                                + "\"/>"));

        Throwable foreign = catchThrowable(() -> runtime.startProcessInstanceByKey("checkedForeign"));
        Throwable operaton = catchThrowable(() -> runtime.startProcessInstanceByKey("checkedOperaton"));

        assertThat(Recorder.objects()).hasSize(1);
        assertThat(foreign).hasRootCauseInstanceOf(IOException.class);
        assertThat(rootCause(foreign)).isSameAs(Recorder.objects().get(0));
        assertThat(foreign.getClass()).isEqualTo(operaton.getClass());
        assertThat(foreign.getMessage()).isEqualTo(operaton.getMessage());
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("checkedForeign")
                        .count())
                .isZero();
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    static Stream<Arguments> operatonDelegateExpressions() {
        return Stream.of(
                Arguments.of(
                        "JavaDelegate",
                        "<serviceTask id=\"work\" camunda:delegateExpression=\"${bean}\">%s</serviceTask>",
                        new OperatonFieldDelegate(),
                        "delegate:x"),
                Arguments.of(
                        "ExecutionListener",
                        "<task id=\"work\"><extensionElements><camunda:executionListener event=\"start\""
                                + " delegateExpression=\"${bean}\">%s"
                                + "</camunda:executionListener></extensionElements></task>",
                        new OperatonFieldExecutionListener(),
                        "listener:x"),
                Arguments.of(
                        "TaskListener",
                        "<userTask id=\"work\"><extensionElements><camunda:taskListener event=\"create\""
                                + " delegateExpression=\"${bean}\">%s"
                                + "</camunda:taskListener></extensionElements></userTask>",
                        new OperatonFieldTaskListener(),
                        "task:x"),
                Arguments.of(
                        "ActivityBehavior",
                        "<serviceTask id=\"work\" camunda:delegateExpression=\"${bean}\">%s</serviceTask>",
                        new OperatonFieldBehavior(),
                        "behavior:x"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operatonDelegateExpressions")
    void operatonDelegateExpressionUnaffected(String kind, String element, Object bean, String expected) {
        String field = "<camunda:field name=\"label\" stringValue=\"x\"/>";
        String fieldInElement =
                kind.endsWith("Listener") ? field : "<extensionElements>" + field + "</extensionElements>";
        String xml = BridgeEngines.bpmn(around("operatonExpression", element.formatted(fieldInElement)));
        Map<Object, Object> beans = Map.of("bean", bean);
        ProcessEngine bridged = BridgeEngines.withBridge("operaton-expression", beans);
        ProcessEngine plain = BridgeEngines.withoutBridge("operaton-expression-plain", beans);
        try {
            assertThat(resultOf(bridged, xml)).isEqualTo(expected);
            assertThat(resultOf(plain, xml)).isEqualTo(expected);
        } finally {
            bridged.close();
            plain.close();
        }
    }

    private static Object resultOf(ProcessEngine target, String xml) {
        BridgeEngines.deploy(target, "operaton-expression.bpmn", xml);
        String id = target.getRuntimeService()
                .startProcessInstanceByKey("operatonExpression")
                .getId();
        return target.getRuntimeService().getVariable(id, "result");
    }

    @Test
    void unloadableClassLeftToOperaton() {
        deploy("unloadable.bpmn", around("unloadableListener", """
                <serviceTask id="work" camunda:class="reference.GreetingDelegate">
                  <extensionElements>
                    <camunda:executionListener event="start" class="reference.AlsoMissing"/>
                  </extensionElements>
                </serviceTask>
                """));
        deploy(
                "unloadable-task.bpmn",
                around("unloadableTask", "<serviceTask id=\"work\" camunda:class=\"reference.DoesNotExist\"/>"));

        // deployment succeeded; at run time Operaton's own class delegates fail with Operaton's own message
        Throwable listener = catchThrowable(() -> runtime.startProcessInstanceByKey("unloadableListener"));
        Throwable task = catchThrowable(() -> runtime.startProcessInstanceByKey("unloadableTask"));

        assertThat(listener)
                .isExactlyInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .hasMessage("ENGINE-09008 Exception while instantiating class 'reference.AlsoMissing': ENGINE-09017"
                        + " Cannot load class 'reference.AlsoMissing': reference.AlsoMissing");
        assertThat(listener.getStackTrace()[2].toString())
                .startsWith("org.operaton.bpm.engine.impl.bpmn.listener.ClassDelegateExecutionListener"
                        + ".getExecutionListenerInstance(");
        assertThat(task)
                .isExactlyInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .hasMessageStartingWith("ENGINE-09008 Exception while instantiating class 'reference.DoesNotExist'");
        assertThat(task.getStackTrace()[2].toString())
                .startsWith("org.operaton.bpm.engine.impl.bpmn.behavior.ClassDelegateActivityBehavior"
                        + ".getActivityBehaviorInstance(");
    }

    @Test
    void processLevelListenerSwapped() {
        deploy("process-listener.bpmn", """
                <process id="processListener" isExecutable="true">
                  <extensionElements>
                    <camunda:executionListener event="start" class="reference.AuditListener"/>
                    <camunda:executionListener event="start" class="%1$s"/>
                    <camunda:executionListener event="end" class="reference.AuditListener"/>
                    <camunda:executionListener event="end" class="%1$s"/>
                  </extensionElements>
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="end"/>
                  <endEvent id="end"/>
                </process>
                """.formatted(OperatonAuditListener.class.getName()));

        runtime.startProcessInstanceByKey("processListener");

        // each Camunda 7 entry equals the Operaton listener's entry right after it: same event, same activity
        List<String> events = Recorder.events();
        assertThat(events).hasSize(4);
        assertThat(events.get(0))
                .isEqualTo(events.get(1).replace("operaton|", ""))
                .startsWith("start:");
        assertThat(events.get(2))
                .isEqualTo(events.get(3).replace("operaton|", ""))
                .startsWith("end:");
    }

    @Test
    void listenerOnEveryElementTypeSwapped() {
        String l = "<extensionElements><camunda:executionListener event=\"start\" class=\"reference.AuditListener\"/>"
                + "</extensionElements>";
        deploy("everything.bpmn", """
                <process id="everything" isExecutable="true">
                  <startEvent id="start">%1$s</startEvent>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="task">
                    <extensionElements><camunda:executionListener event="take"
                      class="reference.AuditListener"/></extensionElements>
                  </sequenceFlow>
                  <task id="task">%1$s</task>
                  <sequenceFlow id="f2" sourceRef="task" targetRef="manual"/>
                  <manualTask id="manual">%1$s</manualTask>
                  <sequenceFlow id="f3" sourceRef="manual" targetRef="script"/>
                  <scriptTask id="script" scriptFormat="juel">%1$s<script>${true}</script></scriptTask>
                  <sequenceFlow id="f4" sourceRef="script" targetRef="send"/>
                  <sendTask id="send" camunda:expression="${true}">%1$s</sendTask>
                  <sequenceFlow id="f5" sourceRef="send" targetRef="rule"/>
                  <businessRuleTask id="rule" camunda:expression="${true}">%1$s</businessRuleTask>
                  <sequenceFlow id="f6" sourceRef="rule" targetRef="service"/>
                  <serviceTask id="service" camunda:expression="${true}">%1$s</serviceTask>
                  <sequenceFlow id="f7" sourceRef="service" targetRef="throw"/>
                  <intermediateThrowEvent id="throw">%1$s</intermediateThrowEvent>
                  <sequenceFlow id="f8" sourceRef="throw" targetRef="xor"/>
                  <exclusiveGateway id="xor">%1$s</exclusiveGateway>
                  <sequenceFlow id="f9" sourceRef="xor" targetRef="or"/>
                  <inclusiveGateway id="or">%1$s</inclusiveGateway>
                  <sequenceFlow id="f10" sourceRef="or" targetRef="and"/>
                  <parallelGateway id="and">%1$s</parallelGateway>
                  <sequenceFlow id="f11" sourceRef="and" targetRef="sub"/>
                  <subProcess id="sub">%1$s
                    <startEvent id="subStart"/>
                    <sequenceFlow id="s1" sourceRef="subStart" targetRef="subEnd"/>
                    <endEvent id="subEnd"/>
                  </subProcess>
                  <sequenceFlow id="f12" sourceRef="sub" targetRef="tx"/>
                  <transaction id="tx">%1$s
                    <startEvent id="txStart"/>
                    <sequenceFlow id="t1" sourceRef="txStart" targetRef="txEnd"/>
                    <endEvent id="txEnd"/>
                  </transaction>
                  <sequenceFlow id="f13" sourceRef="tx" targetRef="call"/>
                  <callActivity id="call" calledElement="callee">%1$s</callActivity>
                  <sequenceFlow id="f14" sourceRef="call" targetRef="mi"/>
                  <serviceTask id="mi" camunda:expression="${true}">%1$s
                    <multiInstanceLoopCharacteristics isSequential="true">
                      <loopCardinality>2</loopCardinality>
                    </multiInstanceLoopCharacteristics>
                  </serviceTask>
                  <sequenceFlow id="f15" sourceRef="mi" targetRef="human"/>
                  <userTask id="human">%1$s</userTask>
                  <sequenceFlow id="f16" sourceRef="human" targetRef="ebg"/>
                  <eventBasedGateway id="ebg">%1$s</eventBasedGateway>
                  <sequenceFlow id="f17" sourceRef="ebg" targetRef="catchMessage"/>
                  <sequenceFlow id="f18" sourceRef="ebg" targetRef="catchTimer"/>
                  <intermediateCatchEvent id="catchMessage">%1$s<messageEventDefinition
                    messageRef="go"/></intermediateCatchEvent>
                  <intermediateCatchEvent id="catchTimer">
                    <timerEventDefinition><timeDuration>PT1H</timeDuration></timerEventDefinition>
                  </intermediateCatchEvent>
                  <sequenceFlow id="f19" sourceRef="catchTimer" targetRef="timerEnd"/>
                  <endEvent id="timerEnd"/>
                  <sequenceFlow id="f20" sourceRef="catchMessage" targetRef="receive"/>
                  <receiveTask id="receive" messageRef="next">%1$s</receiveTask>
                  <sequenceFlow id="f21" sourceRef="receive" targetRef="guarded"/>
                  <userTask id="guarded"/>
                  <boundaryEvent id="boundary" attachedToRef="guarded">%1$s<messageEventDefinition
                    messageRef="leave"/></boundaryEvent>
                  <sequenceFlow id="f22" sourceRef="guarded" targetRef="normalEnd"/>
                  <endEvent id="normalEnd"/>
                  <sequenceFlow id="f23" sourceRef="boundary" targetRef="end"/>
                  <endEvent id="end">%1$s</endEvent>
                </process>
                <process id="callee" isExecutable="true">
                  <startEvent id="calleeStart"/>
                  <sequenceFlow id="c1" sourceRef="calleeStart" targetRef="calleeEnd"/>
                  <endEvent id="calleeEnd"/>
                </process>
                """.formatted(l));

        String id = runtime.startProcessInstanceByKey("everything").getId();
        tasks.complete(
                tasks.createTaskQuery().processInstanceId(id).singleResult().getId());
        runtime.createMessageCorrelation("go").processInstanceId(id).correlate();
        runtime.createMessageCorrelation("next").processInstanceId(id).correlate();
        runtime.createMessageCorrelation("leave").processInstanceId(id).correlate();

        assertThat(runtime.createProcessInstanceQuery().processInstanceId(id).count())
                .isZero();
        List<String> events = Recorder.events();
        SoftAssertions soft = new SoftAssertions();
        for (String element : List.of(
                "start",
                "task",
                "manual",
                "script",
                "send",
                "rule",
                "service",
                "throw",
                "xor",
                "or",
                "and",
                "sub",
                "tx",
                "call",
                "human",
                "ebg",
                "catchMessage",
                "receive",
                "boundary",
                "end")) {
            soft.assertThat(events).as(element).containsOnlyOnce("start:" + element);
        }
        soft.assertThat(events).as("sequence flow").containsOnlyOnce("take:f1");
        soft.assertThat(events.stream().filter("start:mi"::equals).count())
                .as("multi-instance")
                .isEqualTo(2);
        soft.assertThat(events).as("nothing else").hasSize(23);
        soft.assertAll();
    }

    @Test
    void timeoutTaskListenerRuns() {
        deploy("timeout.bpmn", around("timeout", """
                <userTask id="work">
                  <extensionElements>
                    <camunda:taskListener event="timeout" id="reminder" class="reference.TaskAuditListener">
                      <timerEventDefinition><timeDuration>PT1H</timeDuration></timerEventDefinition>
                    </camunda:taskListener>
                  </extensionElements>
                </userTask>
                """));
        String id = runtime.startProcessInstanceByKey("timeout").getId();
        Job timer = management.createJobQuery().processInstanceId(id).timers().singleResult();

        management.executeJob(timer.getId());

        assertThat(Recorder.events()).containsExactly("timeout:work");
    }

    @Test
    void multiInstanceServiceTaskWithForeignDelegate() {
        deploy("mi.bpmn", around("multiInstance", """
                <serviceTask id="work" camunda:class="reference.CountingDelegate">
                  <multiInstanceLoopCharacteristics isSequential="true">
                    <loopCardinality>3</loopCardinality>
                  </multiInstanceLoopCharacteristics>
                </serviceTask>
                """));

        String id = runtime.startProcessInstanceByKey("multiInstance", Map.of("count", 0))
                .getId();

        assertThat(runtime.getVariable(id, "count")).isEqualTo(3);
        assertThat(activeActivities(id)).containsExactly("wait");
    }

    /** A subclass of the Camunda 7 BpmnError crosses as an Operaton BpmnError with the same code and message. */
    @Test
    void foreignBpmnErrorSubclassCrossesAsOperatonBpmnError() {
        org.camunda.bpm.engine.delegate.BpmnError thrown =
                new reference.SubclassedBpmnErrorDelegate.PolicyRejected("rejected by policy");

        RuntimeException crossed = io.github.kthoms.operaton.plugin.camundabridge.core.Exceptions.toOperaton(thrown);

        assertThat(crossed).isExactlyInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class);
        org.operaton.bpm.engine.delegate.BpmnError operatonError = (org.operaton.bpm.engine.delegate.BpmnError) crossed;
        assertThat(operatonError.getErrorCode()).isEqualTo("E1");
        assertThat(operatonError.getMessage()).isEqualTo(thrown.getMessage());
        assertThat(operatonError.getCause()).isSameAs(thrown);

        deploy("error-subclass.bpmn", """
                <process id="bpmnErrorSubclass" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" camunda:class="reference.SubclassedBpmnErrorDelegate"/>
                  <boundaryEvent id="onError" attachedToRef="work">
                    <errorEventDefinition errorRef="E1" camunda:errorCodeVariable="code"
                                          camunda:errorMessageVariable="message"/>
                  </boundaryEvent>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                  <endEvent id="end"/>
                  <sequenceFlow id="f3" sourceRef="onError" targetRef="afterError"/>
                  <userTask id="afterError"/>
                </process>
                """);

        String id = runtime.startProcessInstanceByKey("bpmnErrorSubclass").getId();

        assertThat(activeActivities(id)).containsExactly("afterError");
        assertThat(runtime.getVariable(id, "code")).isEqualTo("E1");
        assertThat(runtime.getVariable(id, "message")).isEqualTo(thrown.getMessage());
        assertThat(runtime.createIncidentQuery().processInstanceId(id).count()).isZero();
    }

    @Test
    void foreignBpmnErrorInAsyncMultiInstanceWithBoundaryAndRetries() {
        deploy("mi-error.bpmn", """
                <process id="miError" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" camunda:class="reference.ThrowOnSecondDelegate">
                    <extensionElements>
                      <camunda:failedJobRetryTimeCycle>R3/PT1M</camunda:failedJobRetryTimeCycle>
                    </extensionElements>
                    <multiInstanceLoopCharacteristics isSequential="true" camunda:asyncBefore="true">
                      <loopCardinality>3</loopCardinality>
                    </multiInstanceLoopCharacteristics>
                  </serviceTask>
                  <boundaryEvent id="onError" attachedToRef="work">
                    <errorEventDefinition errorRef="E1"/>
                  </boundaryEvent>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="afterWork"/>
                  <userTask id="afterWork"/>
                  <sequenceFlow id="f3" sourceRef="onError" targetRef="afterError"/>
                  <userTask id="afterError"/>
                </process>
                """);
        String id = runtime.startProcessInstanceByKey("miError").getId();

        List<Throwable> failures = new ArrayList<>();
        List<Integer> retriesAfterFailure = new ArrayList<>();
        int jobsExecuted = 0;
        for (int round = 0; round < 10; round++) {
            Job job = management.createJobQuery().processInstanceId(id).singleResult();
            if (job == null) {
                break;
            }
            jobsExecuted++;
            Throwable failure = catchThrowable(() -> management.executeJob(job.getId()));
            if (failure != null) {
                failures.add(failure);
                retriesAfterFailure.add(management
                        .createJobQuery()
                        .jobId(job.getId())
                        .singleResult()
                        .getRetries());
            }
        }

        // one job per inner instance (asyncBefore on the loop characteristics; on the activity it marks the
        // multi-instance body): instance 0, instance 1 (fails), its retry (error)
        assertThat(jobsExecuted).isEqualTo(3);
        assertThat(Recorder.events()).containsExactly("run:0", "run:1", "run:1");
        assertThat(failures)
                .singleElement()
                .satisfies(failure -> assertThat(failure)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("transient"));
        assertThat(retriesAfterFailure).containsExactly(2);
        assertThat(activeActivities(id)).containsExactly("afterError");
        assertThat(runtime.createExecutionQuery().processInstanceId(id).count()).isEqualTo(1);
        assertThat(management.createJobQuery().processInstanceId(id).count()).isZero();
        assertThat(runtime.createIncidentQuery().processInstanceId(id).count()).isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(id)
                        .activityId("onError")
                        .count())
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "camunda:variableMappingClass=\"reference.MappingDelegate\"",
                "camunda:variableMappingDelegateExpression=\"${mapper}\""
            })
    void callActivityVariableMappingDelegateRuns(String mapping) {
        deploy("mapping.bpmn", """
                <process id="caller" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="call"/>
                  <callActivity id="call" calledElement="mappedCallee" %s/>
                  <sequenceFlow id="f2" sourceRef="call" targetRef="wait"/>
                  <userTask id="wait"/>
                </process>
                <process id="mappedCallee" isExecutable="true">
                  <startEvent id="calleeStart"/>
                  <sequenceFlow id="c1" sourceRef="calleeStart" targetRef="calleeTask"/>
                  <userTask id="calleeTask"/>
                  <sequenceFlow id="c2" sourceRef="calleeTask" targetRef="calleeEnd"/>
                  <endEvent id="calleeEnd"/>
                </process>
                """.formatted(mapping));

        String caller = startWithName("caller");
        String callee = runtime.createProcessInstanceQuery()
                .superProcessInstanceId(caller)
                .singleResult()
                .getId();
        assertThat(runtime.getVariables(callee)).containsExactly(Map.entry("inName", "Ada"));
        tasks.complete(
                tasks.createTaskQuery().processInstanceId(callee).singleResult().getId());

        assertThat(runtime.getVariable(caller, "outName")).isEqualTo("Ada!");
        assertThat(activeActivities(caller)).containsExactly("wait");
    }

    @Test
    void cmmnCaseExecutionListenerRuns() {
        BridgeEngines.deploy(engine, "audit.cmmn", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:camunda="http://camunda.org/schema/1.0/cmmn"
                             targetNamespace="http://operaton.org/test">
                  <case id="auditCase">
                    <casePlanModel id="plan">
                      <planItem id="PI_review" definitionRef="review"/>
                      <humanTask id="review">
                        <extensionElements>
                          <camunda:caseExecutionListener event="create" class="reference.CaseAuditListener"/>
                          <camunda:variableListener event="create" class="reference.CaseVariableAuditListener"/>
                          <camunda:taskListener event="create" class="reference.AssignListener"/>
                        </extensionElements>
                      </humanTask>
                    </casePlanModel>
                  </case>
                </definitions>
                """);

        String caseInstance =
                engine.getCaseService().createCaseInstanceByKey("auditCase").getId();
        CaseExecution review = engine.getCaseService()
                .createCaseExecutionQuery()
                .caseInstanceId(caseInstance)
                .activityId("PI_review")
                .singleResult();
        engine.getCaseService().setVariableLocal(review.getId(), "decision", "approve");

        assertThat(Recorder.events()).containsExactly("create:PI_review", "variable:create:decision");
        Task task = tasks.createTaskQuery().caseInstanceId(caseInstance).singleResult();
        assertThat(task.getAssignee()).isEqualTo("ada");
    }

    @Test
    void methodExpressionOnForeignBeanReceivesForeignExecution() {
        deploy(
                "guard.bpmn",
                around(
                        "guarded",
                        "<serviceTask id=\"work\" camunda:expression=\"${guard.check(execution)}\""
                                + " camunda:resultVariable=\"ok\"/>"));

        String id = runtime.startProcessInstanceByKey("guarded").getId();

        assertThat(runtime.getVariable(id, "ok")).isEqualTo(true);
        assertThat((String) runtime.getVariable(id, "guardSaw")).startsWith("org.camunda.bpm.engine.");
    }

    @Test
    void foreignDelegateThrowsInsideCommandRollsBackVariables() {
        deploy("rollback.bpmn", """
                <process id="rollback" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="before"/>
                  <userTask id="before"/>
                  <sequenceFlow id="f2" sourceRef="before" targetRef="mark"/>
                  <serviceTask id="mark" camunda:class="reference.MarkerDelegate"/>
                  <sequenceFlow id="f3" sourceRef="mark" targetRef="fail"/>
                  <serviceTask id="fail" camunda:class="reference.FailingDelegate"/>
                  <sequenceFlow id="f4" sourceRef="fail" targetRef="end"/>
                  <endEvent id="end"/>
                </process>
                """);
        String id = runtime.startProcessInstanceByKey("rollback").getId();
        Task before = tasks.createTaskQuery().processInstanceId(id).singleResult();

        assertThatThrownBy(() -> tasks.complete(before.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("boom");

        assertThat(runtime.getVariables(id)).doesNotContainKey("marker");
        assertThat(activeActivities(id)).containsExactly("before");
        assertThat(tasks.createTaskQuery().processInstanceId(id).singleResult().getId())
                .isEqualTo(before.getId());
    }

    @Test
    void optimisticLockingInForeignDelegateIsRetriedNotIncident() {
        deploy(
                "ole.bpmn",
                around(
                        "optimisticLocking",
                        "<serviceTask id=\"work\" camunda:asyncBefore=\"true\""
                                + " camunda:class=\"reference.OptimisticLockingDelegate\"/>"));
        String id = runtime.startProcessInstanceByKey("optimisticLocking").getId();
        Job job = management.createJobQuery().processInstanceId(id).singleResult();

        Throwable thrown = catchThrowable(() -> management.executeJob(job.getId()));

        assertThat(thrown)
                .isExactlyInstanceOf(OptimisticLockingException.class)
                .hasMessage("concurrent update of the order");
        Job afterConflict = management.createJobQuery().processInstanceId(id).singleResult();
        assertThat(afterConflict.getRetries()).isEqualTo(3);
        assertThat(runtime.createIncidentQuery().processInstanceId(id).count()).isZero();

        management.executeJob(afterConflict.getId());

        assertThat(OptimisticLockingDelegate.RUNS.get()).isEqualTo(2);
        assertThat(runtime.getVariable(id, "done")).isEqualTo(true);
        assertThat(activeActivities(id)).containsExactly("wait");
    }

    @Test
    void executionIdentityStableAcrossListenerAndDelegate() {
        deploy("identity.bpmn", around("identity", """
                <serviceTask id="work" camunda:class="reference.IdentityDelegate">
                  <extensionElements>
                    <camunda:executionListener event="start" class="reference.IdentityListener"/>
                  </extensionElements>
                </serviceTask>
                """));

        runtime.startProcessInstanceByKey("identity");
        runtime.startProcessInstanceByKey("identity");

        List<Object> seen = Recorder.objects();
        assertThat(seen).hasSize(4);
        assertThat(seen.get(0)).isInstanceOf(org.camunda.bpm.engine.delegate.DelegateExecution.class);
        assertThat(seen.get(1)).isSameAs(seen.get(0));
        assertThat(seen.get(3)).isSameAs(seen.get(2));
        assertThat(seen.get(2)).isNotSameAs(seen.get(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"countGuard", "boxedCountGuard", "overloadedCountGuard"})
    void methodExpressionLeavesNonForeignArgumentsToTheEngine(String bean) {
        String key = "coerced-" + bean;
        deploy(
                key + ".bpmn",
                around(key, "<serviceTask id=\"work\" camunda:expression=\"${" + bean + ".check(execution, 5)}\"/>"));

        runtime.startProcessInstanceByKey(key);

        // the execution became the Camunda 7 object, the literal 5 (a Long in EL) was coerced by the engine
        String expected = switch (bean) {
            case "countGuard" -> "int:5:work";
            case "boxedCountGuard" -> "Integer:5:work";
            default -> null;
        };
        if (expected != null) {
            assertThat(Recorder.events()).containsExactly(expected);
        } else {
            assertThat(Recorder.events()).singleElement().asString().matches("(int|Integer):5:work");
        }
    }

    static Stream<Arguments> foreignListenerBeansWithFields() {
        String field = "<camunda:field name=\"label\" stringValue=\"x\"/>";
        return Stream.of(
                Arguments.of(
                        "execution listener",
                        (Runnable) () -> runBpmn(
                                "labelExecution",
                                "<task id=\"work\"><extensionElements>"
                                        + "<camunda:executionListener event=\"start\""
                                        + " delegateExpression=\"${labelExecutionListener}\">"
                                        + field + "</camunda:executionListener></extensionElements></task>"),
                        "execution:x"),
                Arguments.of(
                        "task listener",
                        (Runnable) () -> runBpmn(
                                "labelTask",
                                "<userTask id=\"work\"><extensionElements>"
                                        + "<camunda:taskListener event=\"create\""
                                        + " delegateExpression=\"${labelTaskListener}\">"
                                        + field + "</camunda:taskListener></extensionElements></userTask>"),
                        "task:x"),
                Arguments.of(
                        "JavaDelegate as execution listener (delegateExpression)",
                        (Runnable) () -> runBpmn(
                                "labelDelegateExpression",
                                "<task id=\"work\"><extensionElements>"
                                        + "<camunda:executionListener event=\"start\""
                                        + " delegateExpression=\"${labelDelegate}\">"
                                        + field + "</camunda:executionListener></extensionElements></task>"),
                        "delegate:x"),
                Arguments.of(
                        "JavaDelegate as execution listener (class)",
                        (Runnable) () -> runBpmn(
                                "labelDelegateClass",
                                "<task id=\"work\"><extensionElements>"
                                        + "<camunda:executionListener event=\"start\""
                                        + " class=\"reference.LabelDelegate\">"
                                        + field + "</camunda:executionListener></extensionElements></task>"),
                        "delegate:x"),
                Arguments.of(
                        "CMMN case execution listener",
                        (Runnable) () -> runCase(
                                "labelCase",
                                "<camunda:caseExecutionListener event=\"create\""
                                        + " delegateExpression=\"${labelCaseExecutionListener}\">" + field
                                        + "</camunda:caseExecutionListener>"),
                        "case:x"),
                Arguments.of(
                        "CMMN case variable listener",
                        (Runnable) () -> runCase(
                                "labelVariable",
                                "<camunda:variableListener event=\"create\""
                                        + " delegateExpression=\"${labelCaseVariableListener}\">" + field
                                        + "</camunda:variableListener>"),
                        "variable:x"));
    }

    private static void runBpmn(String key, String work) {
        deploy(key + ".bpmn", around(key, work));
        runtime.startProcessInstanceByKey(key);
    }

    /** Creates the case and sets a variable on its human task (for variable listeners). */
    private static void runCase(String key, String extensions) {
        BridgeEngines.deploy(engine, key + ".cmmn", BridgeEngines.cmmnWithHumanTask(key, extensions));
        String caseInstance =
                engine.getCaseService().createCaseInstanceByKey(key).getId();
        CaseExecution review = engine.getCaseService()
                .createCaseExecutionQuery()
                .caseInstanceId(caseInstance)
                .activityId("PI_review")
                .singleResult();
        engine.getCaseService().setVariableLocal(review.getId(), "decision", "approve");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("foreignListenerBeansWithFields")
    void foreignListenerWithFieldOnEveryListenerKind(String kind, Runnable run, String expected) {
        run.run();

        assertThat(Recorder.events()).as(kind).containsExactly(expected);
    }

    @Test
    void deploymentDoesNotInitializeDelegateClasses() {
        assertThat(StaticInitProbe.delegateInitialized).isFalse();
        deploy(
                "static-init.bpmn",
                around(
                        "staticInit",
                        "<serviceTask id=\"work\" camunda:class=\"" + StaticInitDelegate.class.getName() + "\"/>"));
        // a class literal loads the class without initializing it

        assertThat(StaticInitProbe.delegateInitialized).isFalse();

        String id = runtime.startProcessInstanceByKey("staticInit").getId();
        assertThat(StaticInitProbe.delegateInitialized).isTrue();
        assertThat(runtime.getVariable(id, "staticInitDelegateRan")).isEqualTo(true);
    }

    /** An Operaton delegate in the same process as Camunda 7 ones. */
    public static class OperatonMarkerDelegate implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            execution.setVariable("operatonRan", true);
        }
    }

    /** An Operaton delegate throwing the same checked exception as {@code reference.CheckedDelegate}. */
    public static class OperatonCheckedDelegate implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) throws IOException {
            throw new IOException("disk gone");
        }
    }

    /** Records like {@code reference.AuditListener}, marked as Operaton's. */
    public static class OperatonAuditListener implements ExecutionListener {
        @Override
        public void notify(DelegateExecution execution) {
            Recorder.record("operaton|" + execution.getEventName() + ":" + execution.getCurrentActivityId());
        }
    }

    public static class OperatonFieldDelegate implements JavaDelegate {
        private Expression label;

        @Override
        public void execute(DelegateExecution execution) {
            execution.setVariable("result", "delegate:" + label.getValue(execution));
        }
    }

    public static class OperatonFieldExecutionListener implements ExecutionListener {
        private Expression label;

        @Override
        public void notify(DelegateExecution execution) {
            execution.setVariable("result", "listener:" + label.getValue(execution));
        }
    }

    public static class OperatonFieldTaskListener implements TaskListener {
        private Expression label;

        @Override
        public void notify(DelegateTask delegateTask) {
            delegateTask.setVariable("result", "task:" + label.getValue(delegateTask));
        }
    }

    public static class OperatonFieldBehavior implements ActivityBehavior {
        private Expression label;

        @Override
        public void execute(ActivityExecution execution) {
            execution.setVariable("result", "behavior:" + label.getValue(execution));
            execution.leaveActivityViaTransition(
                    execution.getActivity().getOutgoingTransitions().get(0));
        }
    }
}
