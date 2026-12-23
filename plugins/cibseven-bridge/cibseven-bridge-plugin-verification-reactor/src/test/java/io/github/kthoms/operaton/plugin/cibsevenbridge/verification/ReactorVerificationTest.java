/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.cibseven.bpm.engine.delegate.DelegateCaseExecution;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.cibseven.bpm.engine.delegate.TaskListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.pvm.process.ActivityImpl;
import org.cibseven.bpm.engine.impl.pvm.process.ScopeImpl;
import org.cibseven.bpm.engine.impl.util.xml.Element;
import org.cibseven.community.reactor.CamundaReactor;
import org.cibseven.community.reactor.bus.CamundaEventBus;
import org.cibseven.community.reactor.plugin.ReactorProcessEnginePlugin;
import org.cibseven.community.reactor.spring.CamundaReactorAutoConfiguration;
import org.cibseven.community.reactor.spring.CamundaReactorConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.task.Task;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The released CIB seven reactor extension (cibseven-reactor-core, -spring, -spring-starter 2.2.0) on an Operaton
 * engine, wired the way its README does it: the reactor plugin in the engine's plugin list (here the bridge's CIB
 * seven plugin list), the event bus looked up with {@code CamundaReactor.eventBus(...)}, subscribers registered with a
 * selector; and in a Spring Boot 4 application through its own starter.
 */
class ReactorVerificationTest {

    /** A process with one user task between start and end (no listener in the model: the reactor adds them). */
    private static final String PROCESS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                         targetNamespace="http://operaton.org/test">
              <process id="review" name="Review" isExecutable="true" camunda:historyTimeToLive="180">
                <startEvent id="submitted"/>
                <sequenceFlow id="toReview" sourceRef="submitted" targetRef="reviewTask"/>
                <userTask id="reviewTask" name="Review the request"/>
                <sequenceFlow id="toDone" sourceRef="reviewTask" targetRef="done"/>
                <endEvent id="done"/>
              </process>
            </definitions>
            """;

    private final List<String> events = new ArrayList<>();
    private ProcessEngine engine;
    private CamundaEventBus eventBus;

    @BeforeEach
    void startEngine() {
        eventBus = new CamundaEventBus();
        engine = engine(CamundaReactor.plugin(eventBus));
    }

    @AfterEach
    void closeEngine() {
        if (engine != null) {
            engine.close();
        }
    }

    private static ProcessEngine engine(org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin... foreignPlugins) {
        return engine(org.operaton.bpm.engine.ProcessEngineConfiguration.HISTORY_DEFAULT, foreignPlugins);
    }

    private static ProcessEngine engine(
            String history, org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin... foreignPlugins) {
        String name = "reactor-" + UUID.randomUUID();
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory(history);
        CibsevenBridgePlugin bridge = new CibsevenBridgePlugin();
        bridge.setForeignPlugins(List.of(foreignPlugins));
        cfg.setProcessEnginePlugins(List.<ProcessEnginePlugin>of(bridge));
        return cfg.buildProcessEngine();
    }

    private static org.cibseven.bpm.engine.ProcessEngine foreign(ProcessEngine engine) {
        return Bridge.toForeign(engine, org.cibseven.bpm.engine.ProcessEngine.class);
    }

    private void deployReview() {
        engine.getRepositoryService()
                .createDeployment()
                .addString("review.bpmn", PROCESS)
                .deploy();
    }

    /** Subscribes to the process start and end and to the task's create, assignment and complete events. */
    private void subscribe(CamundaEventBus bus) {
        bus.register(
                CamundaReactor.selector().bpmn().type("startEvent").event(ExecutionListener.EVENTNAME_START),
                (ExecutionListener) execution -> events.add("process start:" + describe(execution)));
        bus.register(
                CamundaReactor.selector().bpmn().type("endEvent").event(ExecutionListener.EVENTNAME_END),
                (ExecutionListener) execution -> events.add("process end:" + describe(execution)));
        for (String event : List.of(
                TaskListener.EVENTNAME_CREATE, TaskListener.EVENTNAME_ASSIGNMENT, TaskListener.EVENTNAME_COMPLETE)) {
            bus.register(CamundaReactor.selector().task().process("review").event(event), (TaskListener)
                    task -> events.add("task " + task.getEventName() + ":" + describe(task)));
        }
    }

    private static String describe(DelegateExecution execution) {
        return execution.getCurrentActivityId() + "@"
                + execution.getBpmnModelElementInstance().getElementType().getTypeName();
    }

    private static String describe(DelegateTask task) {
        return task.getTaskDefinitionKey() + "/" + task.getName() + "/" + task.getAssignee();
    }

    @Test
    void allEventsPublished() {
        // the README way: the bus of the reactor plugin, looked up through the engine
        CamundaEventBus bus = CamundaReactor.eventBus(foreign(engine));
        assertThat(bus).isSameAs(eventBus);
        subscribe(bus);
        deployReview();

        String processInstanceId =
                engine.getRuntimeService().startProcessInstanceByKey("review").getId();
        Task task = engine.getTaskService().createTaskQuery().singleResult();
        engine.getTaskService().setAssignee(task.getId(), "demo");
        engine.getTaskService().complete(task.getId());

        assertThat(events)
                .containsExactly(
                        "process start:submitted@startEvent",
                        "task create:reviewTask/Review the request/null",
                        "task assignment:reviewTask/Review the request/demo",
                        "task complete:reviewTask/Review the request/demo",
                        "process end:done@endEvent");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .count())
                .isZero();
    }

    /** Records the activity objects a CIB seven parse listener receives for the user task. */
    static final class ActivityRecorder extends AbstractBpmnParseListener {
        final List<ActivityImpl> activities = new ArrayList<>();
        final List<ScopeImpl> scopes = new ArrayList<>();

        @Override
        public void parseUserTask(Element userTaskElement, ScopeImpl scope, ActivityImpl activity) {
            activities.add(activity);
            scopes.add(scope);
        }
    }

    /** A CIB seven plugin that adds two recording parse listeners, as the reactor adds its own. */
    static final class RecordingPlugin extends AbstractProcessEnginePlugin {
        final ActivityRecorder first = new ActivityRecorder();
        final ActivityRecorder second = new ActivityRecorder();

        @Override
        public void preInit(org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration) {
            List<BpmnParseListener> listeners = configuration.getCustomPostBPMNParseListeners();
            if (listeners == null) {
                listeners = new ArrayList<>();
                configuration.setCustomPostBPMNParseListeners(listeners);
            }
            listeners.add(first);
            listeners.add(second);
        }
    }

    @Test
    void sameActivityWrappedTwiceIsSameFacade() {
        engine.close();
        RecordingPlugin recording = new RecordingPlugin();
        engine = engine(CamundaReactor.plugin(eventBus), recording);

        deployReview();

        assertThat(recording.first.activities).hasSize(1);
        assertThat(recording.second.activities).hasSize(1);
        ActivityImpl activity = recording.first.activities.get(0);
        // two listeners, one engine activity: one facade, with value semantics over the engine object
        assertThat(recording.second.activities.get(0)).isSameAs(activity);
        assertThat(recording.second.scopes.get(0)).isSameAs(recording.first.scopes.get(0));
        assertThat(activity.getActivityId()).isEqualTo("reviewTask");
        assertThat(activity.getProcessDefinition()).isSameAs(recording.first.scopes.get(0));
        org.operaton.bpm.engine.impl.pvm.process.ActivityImpl operaton =
                Bridge.toOperaton(activity, org.operaton.bpm.engine.impl.pvm.process.ActivityImpl.class);
        assertThat(operaton.getId()).isEqualTo("reviewTask");
        assertThat(Bridge.toForeign(operaton, ActivityImpl.class)).isSameAs(activity);
        assertThat(activity)
                .isEqualTo(Bridge.toForeign(operaton, ActivityImpl.class))
                .hasSameHashCodeAs(operaton);
    }

    @Test
    void subscriberExceptionDoesNotCorruptTransaction() {
        CamundaEventBus bus = CamundaReactor.eventBus(foreign(engine));
        AtomicBoolean reject = new AtomicBoolean(true);
        bus.register(CamundaReactor.selector().task().event(TaskListener.EVENTNAME_COMPLETE), (TaskListener) task -> {
            task.setVariable("audited", true);
            if (reject.get()) {
                throw new org.cibseven.bpm.engine.ProcessEngineException("review rejected by the audit");
            }
        });
        deployReview();
        String processInstanceId =
                engine.getRuntimeService().startProcessInstanceByKey("review").getId();
        Task task = engine.getTaskService().createTaskQuery().singleResult();

        assertThatThrownBy(() -> engine.getTaskService().complete(task.getId()))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessage("ENGINE-03051 There was an exception while invoking the TaskListener. Message: 'review"
                        + " rejected by the audit'")
                // the subscriber's exception, as Operaton sees it, caused by the one it threw
                .cause()
                .isInstanceOf(ProcessEngineException.class)
                .hasMessage("review rejected by the audit")
                .cause()
                .isInstanceOf(org.cibseven.bpm.engine.ProcessEngineException.class)
                .hasMessage("review rejected by the audit");

        // the failed command rolled back: the task is open, the subscriber's variable is gone
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .taskId(task.getId())
                        .count())
                .isOne();
        assertThat(engine.getRuntimeService().getVariables(processInstanceId)).isEmpty();

        reject.set(false);
        engine.getTaskService().complete(task.getId());
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .variableName("audited")
                        .singleResult()
                        .getValue())
                .isEqualTo(true);
    }

    /** A case with one human task that starts on its own: the reactor publishes its case and task events. */
    private static final String CASE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                         xmlns:camunda="http://camunda.org/schema/1.0/cmmn"
                         targetNamespace="http://operaton.org/test">
              <case id="claim" name="Claim" camunda:historyTimeToLive="180">
                <casePlanModel id="claimPlan" name="Claim plan">
                  <planItem id="checkItem" definitionRef="check"/>
                  <humanTask id="check" name="Check the claim"/>
                </casePlanModel>
              </case>
            </definitions>
            """;

    @Test
    void caseEventsPublished() {
        CamundaEventBus bus = CamundaReactor.eventBus(foreign(engine));
        bus.register(
                CamundaReactor.selector().cmmn().type("planItem").element("checkItem"),
                (org.cibseven.bpm.engine.delegate.CaseExecutionListener)
                        caseExecution -> events.add("case " + describe(caseExecution)));
        bus.register(CamundaReactor.selector().task().event(TaskListener.EVENTNAME_CREATE), (TaskListener)
                task -> events.add("task " + task.getEventName() + ":" + task.getTaskDefinitionKey()));
        engine.getRepositoryService()
                .createDeployment()
                .addString("claim.cmmn", CASE)
                .deploy();

        engine.getCaseService().createCaseInstanceByKey("claim");

        assertThat(events)
                .containsExactly(
                        // a plan item's events carry its element type (planItem); a human task without a manual
                        // activation rule starts without being enabled; its task is keyed by the plan item id
                        "case create:checkItem@planItem", "case start:checkItem@planItem", "task create:checkItem");
    }

    private static String describe(DelegateCaseExecution caseExecution) {
        return caseExecution.getEventName() + ":" + caseExecution.getActivityId() + "@"
                + caseExecution.getCmmnModelElementInstance().getElementType().getTypeName();
    }

    /** A CIB seven task listener in the model: with the reactor listener first, it runs after the reactor's. */
    public static final class ModelTaskListener implements TaskListener {
        static final List<String> CALLS = new ArrayList<>();

        @Override
        public void notify(DelegateTask delegateTask) {
            CALLS.add("model " + delegateTask.getEventName());
        }
    }

    /**
     * Reactor listener first on a plain engine, on a user task without a listener in its model: the reactor's create
     * listener still runs (its parse listener puts it first in the task definition's create listeners).
     */
    @Test
    void reactorListenerFirstOnTaskWithoutModelListener() {
        engine.close();
        CamundaEventBus bus = new CamundaEventBus();
        engine = engine(new ReactorProcessEnginePlugin(bus, true));
        assertThat(CamundaReactor.eventBus(foreign(engine))).isSameAs(bus);
        bus.register(CamundaReactor.selector().task().event(TaskListener.EVENTNAME_CREATE), (TaskListener)
                task -> events.add("task " + task.getEventName() + ":" + task.getTaskDefinitionKey()));
        deployReview();

        engine.getRuntimeService().startProcessInstanceByKey("review");

        assertThat(events).containsExactly("task create:reviewTask");
    }

    /**
     * The same at history level none: the reactor's create listener does not run. The reactor sets the task
     * definition's listener map with {@code setTaskListeners}, which only assigns the field; the listeners the engine
     * runs are rebuilt by {@code addTaskListener} or {@code addBuiltInTaskListener}, and at the default history level
     * the engine's HistoryParseListener calls {@code addBuiltInTaskListener} on every user task. At history level
     * none the engine installs no HistoryParseListener, so nothing rebuilds the list. CIB seven 2.2.0's
     * TaskDefinition and default parse listeners are the same (bytecode), so CIB seven loses it too: the reactor's
     * behaviour, not the bridge's, pinned here so a change shows.
     */
    @Test
    void reactorListenerFirstAtHistoryNoneDoesNotRun() {
        engine.close();
        CamundaEventBus bus = new CamundaEventBus();
        engine = engine(
                org.operaton.bpm.engine.ProcessEngineConfiguration.HISTORY_NONE,
                new ReactorProcessEnginePlugin(bus, true));
        bus.register(CamundaReactor.selector().task().event(TaskListener.EVENTNAME_CREATE), (TaskListener)
                task -> events.add("task " + task.getEventName() + ":" + task.getTaskDefinitionKey()));
        deployReview();

        engine.getRuntimeService().startProcessInstanceByKey("review");

        assertThat(events).isEmpty();
        assertThat(engine.getTaskService().createTaskQuery().count()).isOne();
    }

    /**
     * With the reactor installed, a process with an input/output mapping and a property and a case with a sentry
     * deploy and run: the reactor's parse and transform listeners receive them (CIB seven deploys them too).
     */
    @Test
    void inputOutputPropertyAndSentryDeployAndRun() {
        CamundaEventBus bus = CamundaReactor.eventBus(foreign(engine));
        bus.register(CamundaReactor.selector().task().event(TaskListener.EVENTNAME_CREATE), (TaskListener)
                task -> events.add("task " + task.getEventName() + ":" + task.getTaskDefinitionKey() + " amount="
                        + task.getVariable("amount")));
        engine.getRepositoryService()
                .createDeployment()
                .addString("mapped.bpmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                                     targetNamespace="http://operaton.org/test">
                          <process id="mapped" isExecutable="true" camunda:historyTimeToLive="180">
                            <startEvent id="start"/>
                            <sequenceFlow id="f1" sourceRef="start" targetRef="approve"/>
                            <userTask id="approve">
                              <extensionElements>
                                <camunda:inputOutput>
                                  <camunda:inputParameter name="amount">42</camunda:inputParameter>
                                </camunda:inputOutput>
                              </extensionElements>
                              <property id="approvedProperty" name="approved"/>
                            </userTask>
                            <sequenceFlow id="f2" sourceRef="approve" targetRef="end"/>
                            <endEvent id="end"/>
                          </process>
                        </definitions>
                        """)
                .addString("sentry.cmmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                                     xmlns:camunda="http://camunda.org/schema/1.0/cmmn"
                                     targetNamespace="http://operaton.org/test">
                          <case id="guarded" camunda:historyTimeToLive="180">
                            <casePlanModel id="guardedPlan">
                              <planItem id="firstItem" definitionRef="first"/>
                              <planItem id="secondItem" definitionRef="second">
                                <entryCriterion sentryRef="afterFirst"/>
                              </planItem>
                              <sentry id="afterFirst">
                                <planItemOnPart sourceRef="firstItem"><standardEvent>complete</standardEvent></planItemOnPart>
                              </sentry>
                              <humanTask id="first"/>
                              <humanTask id="second"/>
                            </casePlanModel>
                          </case>
                        </definitions>
                        """)
                .deploy();

        String processInstanceId =
                engine.getRuntimeService().startProcessInstanceByKey("mapped").getId();
        Task approve = engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        engine.getTaskService().complete(approve.getId());
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .count())
                .isZero();

        String caseInstanceId =
                engine.getCaseService().createCaseInstanceByKey("guarded").getId();
        Task first = engine.getTaskService()
                .createTaskQuery()
                .caseInstanceId(caseInstanceId)
                .singleResult();
        engine.getTaskService().complete(first.getId());

        assertThat(events)
                .containsExactly(
                        "task create:approve amount=42",
                        "task create:firstItem amount=null",
                        "task create:secondItem amount=null");
    }

    /** The Spring Boot 4 application: Operaton's starter, the bridge starter and the reactor's starter. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {}

    @Test
    void springStarterAutowires() {
        ModelTaskListener.CALLS.clear();
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(App.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "spring.datasource.url=jdbc:h2:mem:reactor-starter-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1",
                        "operaton.bpm.database.schema-update=true",
                        "operaton.bpm.job-execution.enabled=false",
                        "camunda.bpm.reactor.reactor-listener-first-on-user-task=true")
                .run()) {
            assertThat(context.getBeansOfType(CamundaReactorAutoConfiguration.class))
                    .hasSize(1);
            ReactorProcessEnginePlugin plugin = context.getBean(ReactorProcessEnginePlugin.class);
            assertThat(plugin.isReactorListenerFirstOnUserTask()).isTrue();
            CamundaEventBus bus = context.getBean(CamundaEventBus.class);
            assertThat(plugin.getEventBus()).isSameAs(bus);
            // the artifacts behind the starter, each one used: cibseven-reactor-spring declares the configuration the
            // starter imports (and the bean of the plugin and the bus above), cibseven-reactor-eventbus the bus
            // implementation under CamundaEventBus
            assertThat(context.getBean(CamundaReactorConfiguration.class)).isNotNull();
            assertThat(jarOf(CamundaReactorConfiguration.class)).startsWith("cibseven-reactor-spring-");
            assertThat(jarOf(org.cibseven.community.reactor.projectreactor.EventBus.class))
                    .startsWith("cibseven-reactor-eventbus-");
            assertThat(context.getBean(org.cibseven.community.reactor.projectreactor.EventBus.class))
                    .isNotNull();
            ProcessEngine processEngine = context.getBean(ProcessEngine.class);
            CibsevenBridgePlugin bridge = context.getBean(CibsevenBridgePlugin.class);
            assertThat(bridge.getForeignPlugins()).containsExactly(plugin);
            // the README way, through the default engine
            assertThat(CamundaReactor.eventBus()).isSameAs(bus);

            bus.register(CamundaReactor.selector().task().event(TaskListener.EVENTNAME_CREATE), (TaskListener)
                    task -> ModelTaskListener.CALLS.add("reactor " + task.getEventName()));
            processEngine
                    .getRepositoryService()
                    .createDeployment()
                    .addString("ordered.bpmn", """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                         xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                                         targetNamespace="http://operaton.org/test">
                              <process id="ordered" isExecutable="true" camunda:historyTimeToLive="180">
                                <startEvent id="start"/>
                                <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                                <userTask id="work">
                                  <extensionElements>
                                    <camunda:taskListener event="create" class="%s"/>
                                  </extensionElements>
                                </userTask>
                              </process>
                            </definitions>
                            """.formatted(ModelTaskListener.class.getName()))
                    .deploy();

            processEngine.getRuntimeService().startProcessInstanceByKey("ordered");

            assertThat(ModelTaskListener.CALLS).containsExactly("reactor create", "model create");
        }
    }

    /** The file name of the jar a class was loaded from. */
    private static String jarOf(Class<?> type) {
        return java.nio.file.Path.of(java.net.URI.create(
                        type.getProtectionDomain().getCodeSource().getLocation().toString()))
                .getFileName()
                .toString();
    }
}
