/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * SLAs on a real engine with the plugin applied. The clock is fixed to {@link EngineFixtures#T0}; the job executor
 * is off, a test moves the clock and executes the breach job itself.
 */
class SlaDeadlinesEngineTest {

    static final RecordingListener BREACHES = new RecordingListener();
    static final SlaDeadlinesPlugin PLUGIN = new SlaDeadlinesPlugin();

    static {
        PLUGIN.setDefaultSlasLines("plain-process=PT1H");
        PLUGIN.addBreachListener(BREACHES);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> cfg.getProcessEnginePlugins().add(PLUGIN))
            .closeEngineAfterAllTests()
            .build();

    ProcessEngine processEngine;

    @BeforeEach
    void setUp() {
        processEngine = engine.getProcessEngine();
        EngineFixtures.clockAt(T0);
        BREACHES.clear();
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        EngineFixtures.cleanUp(processEngine);
    }

    private void executeDueJob(String processInstanceId) {
        List<Job> due = processInstanceJobs(processInstanceId).stream()
                .filter(j -> !j.getDuedate()
                        .toInstant()
                        .isAfter(ClockUtil.getCurrentTime().toInstant()))
                .toList();
        assertThat(due).as("jobs due at %s", ClockUtil.getCurrentTime()).hasSize(1);
        processEngine.getManagementService().executeJob(due.get(0).getId());
    }

    private List<Job> processInstanceJobs(String processInstanceId) {
        return EngineFixtures.jobs(processEngine, processInstanceId);
    }

    @Test
    void schedulesOneTimerJobPerSlaWithTheDeclaredDeadline() {
        EngineFixtures.deploy(processEngine, "support-ticket");

        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1001");

        List<Job> jobs = processInstanceJobs(id);
        assertThat(jobs).hasSize(2);
        assertThat(EngineFixtures.due(jobs.get(0))).isEqualTo(T0.plus(Duration.ofHours(4)));
        assertThat(EngineFixtures.due(jobs.get(1))).isEqualTo(T0.plus(Duration.ofHours(8)));
        assertThat(jobs).allSatisfy(job -> assertThat(job.getRetries()).isEqualTo(3));
        assertThat(jobs.get(0).getProcessInstanceId())
                .as("the task SLA is a timer of the engine")
                .isEqualTo(id);
        assertThat(jobs.get(1).getProcessInstanceId())
                .as("the process SLA is bound to no instance and no execution")
                .isNull();
        assertThat(jobs.get(1).getExecutionId()).isNull();
        assertThat(jobs.get(1).getDeploymentId()).isNull();
        assertThat(jobs.get(1).getProcessDefinitionId()).isNull();
    }

    @Test
    void reportsATaskBreachWithBusinessKeyAndTaskAfterTheDeadline() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1001");
        Task triage = EngineFixtures.task(processEngine, id, "triage");
        processEngine.getTaskService().setAssignee(triage.getId(), "alice");

        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)).minusSeconds(1));
        assertThat(EngineFixtures.executableJobs(processEngine, id)).isZero();
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)));
        assertThat(EngineFixtures.executableJobs(processEngine, id)).isEqualTo(1);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)).plusSeconds(30));
        executeDueJob(id);

        assertThat(BREACHES.breaches()).hasSize(1);
        SlaBreach breach = BREACHES.breaches().get(0);
        assertThat(breach.scope()).isEqualTo(SlaScope.TASK);
        assertThat(breach.slaName()).isEqualTo("first-response");
        assertThat(breach.duration()).isEqualTo("PT4H");
        assertThat(breach.processDefinitionKey()).isEqualTo("support-ticket");
        assertThat(breach.processInstanceId()).isEqualTo(id);
        assertThat(breach.businessKey()).isEqualTo("T-1001");
        assertThat(breach.activityId()).isEqualTo("triage");
        assertThat(breach.taskId()).isEqualTo(triage.getId());
        assertThat(breach.taskName()).isEqualTo("Triage ticket");
        assertThat(breach.taskAssignee()).isEqualTo("alice");
        assertThat(breach.tenantId()).isNull();
        assertThat(breach.deadline()).isEqualTo(T0.plus(Duration.ofHours(4)));
        assertThat(breach.detectedAt()).isEqualTo(T0.plus(Duration.ofHours(4)).plusSeconds(30));
        assertThat(breach.overdue()).isEqualTo(Duration.ofSeconds(30));
        assertThat(breach.engineName()).isEqualTo(processEngine.getName());
        assertThat(processInstanceJobs(id))
                .as("the breach job ran once, the process SLA is left")
                .hasSize(1);
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .as("a breach does not touch the instance")
                .isEqualTo(1);
    }

    @Test
    void reportsAProcessBreachAfterTheTaskSla() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1002");

        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)));
        executeDueJob(id);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(8)));
        executeDueJob(id);

        assertThat(BREACHES.breaches()).extracting(SlaBreach::scope).containsExactly(SlaScope.TASK, SlaScope.PROCESS);
        SlaBreach process = BREACHES.breaches().get(1);
        assertThat(process.slaName()).isEqualTo("resolution");
        assertThat(process.businessKey()).isEqualTo("T-1002");
        assertThat(process.activityId()).isNull();
        assertThat(process.taskId()).isNull();
        assertThat(process.taskName()).isNull();
        assertThat(process.deadline()).isEqualTo(T0.plus(Duration.ofHours(8)));
        assertThat(processInstanceJobs(id)).isEmpty();
    }

    @Test
    void completingTheTaskRemovesItsBreachJobAndKeepsTheProcessJob() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1003");

        processEngine
                .getTaskService()
                .complete(EngineFixtures.task(processEngine, id, "triage").getId());

        List<Job> jobs = processInstanceJobs(id);
        assertThat(jobs).hasSize(1);
        assertThat(EngineFixtures.due(jobs.get(0))).isEqualTo(T0.plus(Duration.ofHours(8)));
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(5)));
        assertThat(EngineFixtures.executableJobs(processEngine, id)).isZero();
        assertThat(BREACHES.breaches()).isEmpty();
    }

    @Test
    void endingTheProcessInstanceRemovesEveryBreachJob() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1004");
        var tasks = processEngine.getTaskService();

        tasks.complete(EngineFixtures.task(processEngine, id, "triage").getId());
        tasks.complete(EngineFixtures.task(processEngine, id, "resolve").getId());

        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .isZero();
        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @Test
    void cancellingTheProcessInstanceRemovesEveryBreachJob() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1005");
        assertThat(processInstanceJobs(id)).hasSize(2);

        processEngine.getRuntimeService().deleteProcessInstance(id, "withdrawn by the customer");

        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
        assertThat(BREACHES.breaches()).isEmpty();
    }

    @Test
    void cancellingTheProcessInstanceSkippingCustomListenersRemovesEveryBreachJob() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1006");

        processEngine.getRuntimeService().deleteProcessInstance(id, "withdrawn", true);

        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @Test
    void anInterruptingBoundaryEventThatCancelsTheTaskRemovesItsBreachJob() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1007");

        processEngine.getRuntimeService().correlateMessage("cancel");

        assertThat(EngineFixtures.task(processEngine, id, "triage")).isNull();
        List<Job> jobs = processInstanceJobs(id);
        assertThat(jobs).as("only the process SLA is left").hasSize(1);
        assertThat(EngineFixtures.due(jobs.get(0))).isEqualTo(T0.plus(Duration.ofHours(8)));
    }

    @Test
    void cancellingTheTaskByProcessInstanceModificationRemovesItsBreachJob() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1008");

        processEngine
                .getRuntimeService()
                .createProcessInstanceModification(id)
                .startBeforeActivity("resolve")
                .cancelAllForActivity("triage")
                .execute();

        List<Job> jobs = processInstanceJobs(id);
        assertThat(jobs).hasSize(1);
        assertThat(EngineFixtures.due(jobs.get(0))).isEqualTo(T0.plus(Duration.ofHours(8)));
    }

    @Test
    void startingATaskByModificationSchedulesItsBreachJob() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1009");
        processEngine
                .getTaskService()
                .complete(EngineFixtures.task(processEngine, id, "triage").getId());
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));

        processEngine
                .getRuntimeService()
                .createProcessInstanceModification(id)
                .startBeforeActivity("triage")
                .execute();

        assertThat(processInstanceJobs(id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(5)), T0.plus(Duration.ofHours(8)));
    }

    @Test
    void completingTheTaskAfterItsBreachLeavesNoJobBehind() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1010");
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)));
        executeDueJob(id);

        processEngine
                .getTaskService()
                .complete(EngineFixtures.task(processEngine, id, "triage").getId());

        assertThat(processInstanceJobs(id)).hasSize(1);
        assertThat(BREACHES.breaches()).hasSize(1);
    }

    @Test
    void everyInstanceOfAMultiInstanceTaskHasItsOwnBreachJob() {
        EngineFixtures.deploy(processEngine, "multi-instance");
        String id = EngineFixtures.start(processEngine, "multi-instance", "M-1");
        assertThat(processInstanceJobs(id)).hasSize(3);
        List<Task> reviews = processEngine
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(id)
                .list();
        assertThat(reviews).hasSize(3);

        processEngine.getTaskService().complete(reviews.get(0).getId());

        assertThat(processInstanceJobs(id)).hasSize(2);
        EngineFixtures.clockAt(T0.plus(Duration.ofDays(1)));
        processInstanceJobs(id)
                .forEach(job -> processEngine.getManagementService().executeJob(job.getId()));
        assertThat(BREACHES.breaches())
                .extracting(SlaBreach::taskId)
                .containsExactlyInAnyOrder(
                        reviews.get(1).getId(), reviews.get(2).getId());
    }

    @Test
    void evaluatesAnExpressionDurationWhenTheTaskIsCreated() {
        EngineFixtures.deploy(processEngine, "expression-sla");

        String id = processEngine
                .getRuntimeService()
                .startProcessInstanceByKey("expression-sla", Map.of("slaDuration", "PT2H"))
                .getId();

        assertThat(processInstanceJobs(id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(2)));
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(2)));
        executeDueJob(id);
        assertThat(BREACHES.breaches()).singleElement().satisfies(b -> {
            assertThat(b.duration()).isEqualTo("${slaDuration}");
            assertThat(b.slaName()).isEqualTo("work");
        });
    }

    @Test
    void anExpressionThatEvaluatesToNoDurationFailsTheStartAndLeavesNothingBehind() {
        EngineFixtures.deploy(processEngine, "expression-sla");

        assertThatThrownBy(() -> processEngine
                        .getRuntimeService()
                        .startProcessInstanceByKey("expression-sla", Map.of("slaDuration", "four hours")))
                .hasMessageContaining("Exception while resolving duedate 'four hours'");

        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @Test
    void anExpressionThatEvaluatesToAnObjectFailsTheStart() {
        EngineFixtures.deploy(processEngine, "expression-sla");

        assertThatThrownBy(() -> processEngine
                        .getRuntimeService()
                        .startProcessInstanceByKey("expression-sla", Map.of("slaDuration", 4)))
                .hasMessageContaining("Timer 'work' was not configured with a valid duration/time");
    }

    @Test
    void evaluatesTheExpressionOfAProcessSlaWhenTheInstanceStarts() {
        EngineFixtures.deploy(processEngine, "process-expression");

        String id = processEngine
                .getRuntimeService()
                .startProcessInstanceByKey("process-expression", Map.of("slaDuration", "PT3H"))
                .getId();

        assertThat(processInstanceJobs(id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(3)));
    }

    @Test
    void aProcessExpressionThatYieldsNoDurationFailsTheStartWithContext() {
        EngineFixtures.deploy(processEngine, "process-expression");

        assertThatThrownBy(() -> processEngine
                        .getRuntimeService()
                        .startProcessInstanceByKey("process-expression", Map.of("slaDuration", 4)))
                .hasStackTraceContaining("evaluated to java.lang.Integer, expected a duration text such as PT4H");
        assertThatThrownBy(() -> processEngine
                        .getRuntimeService()
                        .startProcessInstanceByKey("process-expression", Map.of("slaDuration", "soon")))
                .hasStackTraceContaining("'soon' is not an ISO 8601 duration");

        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @Test
    void aProcessThatStartsAndEndsInOneCommandLeavesNoBreachJob() {
        EngineFixtures.deploy(processEngine, "process-expression");

        processEngine.getRuntimeService().startProcessInstanceByKey("instant-process");

        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @Test
    void aProcessWithoutAnSlaAndWithoutADefaultGetsNoJob() {
        EngineFixtures.deploy(processEngine, "no-sla-process");

        String id = EngineFixtures.start(processEngine, "no-sla-process", null);

        assertThat(processInstanceJobs(id)).isEmpty();
    }

    @Test
    void aProcessWithoutAnSlaGetsTheDefaultOfItsKey() {
        EngineFixtures.deploy(processEngine, "plain-process");

        String id = EngineFixtures.start(processEngine, "plain-process", "P-1");

        assertThat(processInstanceJobs(id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(1)));
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));
        executeDueJob(id);
        assertThat(BREACHES.breaches()).singleElement().satisfies(b -> {
            assertThat(b.scope()).isEqualTo(SlaScope.PROCESS);
            assertThat(b.slaName()).isEqualTo("process");
            assertThat(b.duration()).isEqualTo("PT1H");
            assertThat(b.businessKey()).isEqualTo("P-1");
        });
    }

    @Test
    void anInterruptingEventSubProcessKeepsTheProcessBreachJobAndItStillFires() {
        EngineFixtures.deploy(processEngine, "interrupting-event-subprocess");
        String id = EngineFixtures.start(processEngine, "interrupting-event-subprocess", "E-1");
        assertThat(processInstanceJobs(id)).hasSize(1);

        processEngine.getRuntimeService().correlateMessage("escalate");

        assertThat(EngineFixtures.task(processEngine, id, "escalated")).isNotNull();
        assertThat(processInstanceJobs(id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(8)));
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(8)));
        executeDueJob(id);
        assertThat(BREACHES.breaches())
                .singleElement()
                .satisfies(b -> assertThat(b.scope()).isEqualTo(SlaScope.PROCESS));
    }

    @Test
    void movingTheTokenOfTheOnlyActivityLikeCockpitKeepsTheProcessBreachJobAndRearmsTheTask() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "P-9");
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));
        String triageInstance = processEngine
                .getRuntimeService()
                .getActivityInstance(id)
                .getChildActivityInstances()[0]
                .getId();

        processEngine
                .getRuntimeService()
                .createProcessInstanceModification(id)
                .startBeforeActivity("triage")
                .cancelActivityInstance(triageInstance)
                .execute();

        assertThat(processInstanceJobs(id))
                .as("the task SLA starts again from now, the process SLA keeps its deadline")
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(5)), T0.plus(Duration.ofHours(8)));
    }

    @Test
    void aModificationThatEndsTheInstanceLeavesAProcessJobThatIsDroppedWhenDue() {
        EngineFixtures.deploy(processEngine, "plain-process");
        String id = EngineFixtures.start(processEngine, "plain-process", "P-10");

        processEngine
                .getRuntimeService()
                .createProcessInstanceModification(id)
                .cancelAllForActivity("work")
                .execute();

        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .isZero();
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));
        var orphans = processEngine
                .getManagementService()
                .createJobQuery()
                .executable()
                .list();
        assertThat(orphans).hasSize(1);
        processEngine.getManagementService().executeJob(orphans.get(0).getId());
        assertThat(BREACHES.breaches()).isEmpty();
        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @Test
    void aParallelBranchEndingKeepsTheProcessBreachJobAndMovesTheTaskJobWithItsBranch() {
        EngineFixtures.deploy(processEngine, "parallel-branches");
        String id = EngineFixtures.start(processEngine, "parallel-branches", "B-1");
        assertThat(processInstanceJobs(id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(2)), T0.plus(Duration.ofHours(8)));

        processEngine
                .getTaskService()
                .complete(EngineFixtures.task(processEngine, id, "right").getId());

        assertThat(processInstanceJobs(id))
                .as("completing the right branch must not remove either SLA")
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(2)), T0.plus(Duration.ofHours(8)));
        processEngine
                .getTaskService()
                .complete(EngineFixtures.task(processEngine, id, "left").getId());
        assertThat(processInstanceJobs(id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(8)));
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(9)));
        executeDueJob(id);
        assertThat(BREACHES.breaches()).singleElement().satisfies(b -> {
            assertThat(b.scope()).isEqualTo(SlaScope.PROCESS);
            assertThat(b.overdue()).isEqualTo(Duration.ofHours(1));
        });
    }

    @Test
    void suspendingTheProcessInstanceSuspendsTheTaskSlaAndActivatingResumesIt() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "S-1");

        processEngine.getRuntimeService().suspendProcessInstanceById(id);
        assertThat(processInstanceJobs(id))
                .as("task SLA (engine timer) suspended, process SLA keeps running")
                .extracting(Job::isSuspended)
                .containsExactly(true, false);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(4)));
        assertThat(EngineFixtures.executableJobs(processEngine, id)).isZero();

        processEngine.getRuntimeService().activateProcessInstanceById(id);
        assertThat(processInstanceJobs(id)).extracting(Job::isSuspended).containsExactly(false, false);
        assertThat(EngineFixtures.executableJobs(processEngine, id)).isEqualTo(1);
    }

    @Test
    void suspendingTheProcessDefinitionAndActivatingOnlyTheInstanceLeavesNoTaskJobSuspendedForGood() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "S-2");

        processEngine.getRepositoryService().suspendProcessDefinitionByKey("support-ticket", true, null);
        assertThat(processInstanceJobs(id)).extracting(Job::isSuspended).containsExactly(true, false);
        processEngine.getRuntimeService().activateProcessInstanceById(id);

        assertThat(processInstanceJobs(id)).extracting(Job::isSuspended).containsExactly(false, false);
    }

    @Test
    void theProcessBreachFiresEvenWhileTheInstanceIsSuspended() {
        EngineFixtures.deploy(processEngine, "plain-process");
        String id = EngineFixtures.start(processEngine, "plain-process", "S-3");
        processEngine.getRuntimeService().suspendProcessInstanceById(id);

        EngineFixtures.clockAt(T0.plus(Duration.ofHours(1)));
        executeDueJob(id);

        assertThat(BREACHES.breaches())
                .singleElement()
                .satisfies(b -> assertThat(b.businessKey()).isEqualTo("S-3"));
    }

    @Test
    void aMigratedInstanceKeepsItsBreachJobsAndTheyStillWorkOnTheNewDefinition() {
        EngineFixtures.deploy(processEngine, "support-ticket");
        String id = EngineFixtures.start(processEngine, "support-ticket", "M-9");
        EngineFixtures.deploy(processEngine, "support-ticket");
        var definitions = processEngine
                .getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("support-ticket")
                .orderByProcessDefinitionVersion()
                .asc()
                .list();
        assertThat(definitions).hasSize(2);
        var plan = processEngine
                .getRuntimeService()
                .createMigrationPlan(
                        definitions.get(0).getId(), definitions.get(1).getId())
                .mapEqualActivities()
                .build();

        processEngine
                .getRuntimeService()
                .newMigration(plan)
                .processInstanceIds(id)
                .execute();

        assertThat(processInstanceJobs(id)).hasSize(2);
        processEngine
                .getTaskService()
                .complete(EngineFixtures.task(processEngine, id, "triage").getId());
        assertThat(processInstanceJobs(id))
                .as("the task job goes with the task")
                .hasSize(1);
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(8)));
        executeDueJob(id);
        assertThat(BREACHES.breaches()).singleElement().satisfies(b -> {
            assertThat(b.scope()).isEqualTo(SlaScope.PROCESS);
            assertThat(b.processDefinitionId()).isEqualTo(definitions.get(1).getId());
        });
    }

    @Test
    void aModelInTheCamundaNamespaceKeepsItsOwnTaskListenersNextToTheSla() {
        EngineFixtures.deploy(processEngine, "camunda-namespace");

        String id = EngineFixtures.start(processEngine, "camunda-namespace", "C-1");

        assertThat(processEngine.getRuntimeService().getVariable(id, "createListenerRan"))
                .as("the create listener of the model ran")
                .isEqualTo(true);
        assertThat(processInstanceJobs(id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(2)));
        processEngine
                .getTaskService()
                .complete(EngineFixtures.task(processEngine, id, "work").getId());
        assertThat(processEngine
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("completeListenerRan")
                        .count())
                .as("the complete listener of the model ran")
                .isEqualTo(1);
        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @Test
    void aModelWithTenantsKeepsTheTenantOnTheJobsAndTheBreach() {
        processEngine
                .getRepositoryService()
                .createDeployment()
                .tenantId("tenant-a")
                .addClasspathResource("processes/plain-process.bpmn20.xml")
                .addClasspathResource("processes/support-ticket.bpmn20.xml")
                .deploy();
        var runtime = processEngine.getRuntimeService();
        String ended = runtime.createProcessInstanceByKey("plain-process")
                .processDefinitionTenantId("tenant-a")
                .businessKey("TEN-1")
                .execute()
                .getId();
        assertThat(processInstanceJobs(ended))
                .hasSize(1)
                .allSatisfy(job -> assertThat(job.getTenantId()).isEqualTo("tenant-a"));
        processEngine
                .getTaskService()
                .complete(EngineFixtures.task(processEngine, ended, "work").getId());
        assertThat(processEngine.getManagementService().createJobQuery().count())
                .as("ending the instance removes its tenant job")
                .isZero();

        String late = runtime.createProcessInstanceByKey("support-ticket")
                .processDefinitionTenantId("tenant-a")
                .businessKey("TEN-2")
                .execute()
                .getId();
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(8)));
        processInstanceJobs(late)
                .forEach(job -> processEngine.getManagementService().executeJob(job.getId()));

        assertThat(BREACHES.breaches())
                .extracting(SlaBreach::scope, SlaBreach::tenantId, SlaBreach::businessKey)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(SlaScope.TASK, "tenant-a", "TEN-2"),
                        org.assertj.core.groups.Tuple.tuple(SlaScope.PROCESS, "tenant-a", "TEN-2"));
    }
}
