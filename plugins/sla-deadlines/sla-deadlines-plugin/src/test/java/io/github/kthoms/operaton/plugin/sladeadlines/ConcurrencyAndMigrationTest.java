/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.jobexecutor.DefaultJobExecutor;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.runtime.Job;

/**
 * The shapes that move, merge and re-attach executions (a parallel fork that is not in the start transaction, a join,
 * a non-interrupting event sub process), at every history level, and the migration of such instances. The SLAs must
 * survive all of them.
 */
class ConcurrencyAndMigrationTest {

    final RecordingListener listener = new RecordingListener();
    ProcessEngine engine;

    @BeforeEach
    void setUp() {
        EngineFixtures.clockAt(T0);
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        if (engine != null) {
            engine.close();
        }
    }

    private ProcessEngine engine(String history) {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.addBreachListener(listener);
        engine = EngineBuilder.configuration(EngineBuilder.newDatabaseUrl(), plugin, history)
                .buildProcessEngine();
        return engine;
    }

    private void complete(String instance, String task) {
        engine.getTaskService()
                .complete(EngineFixtures.task(engine, instance, task).getId());
    }

    private List<String> dues(String instance) {
        return EngineFixtures.jobs(engine, instance).stream()
                .map(job -> job.getDuedate().toInstant().toString())
                .toList();
    }

    private static String at(long hours) {
        return T0.plus(Duration.ofHours(hours)).toString();
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "activity", "audit", "full"})
    void aForkAfterAWaitStateAndAJoinKeepTheProcessSlaInEveryOrderAndHistoryLevel(String history) {
        engine(history);
        EngineFixtures.deploy(engine, "fork-after-wait");
        for (boolean leftFirst : new boolean[] {true, false}) {
            listener.clear();
            String id = EngineFixtures.start(engine, "fork-after-wait", "J-" + history + leftFirst);
            complete(id, "intake");
            assertThat(dues(id)).containsExactly(at(2), at(3), at(8));

            complete(id, leftFirst ? "left" : "right");
            assertThat(dues(id))
                    .as(
                            "history %s, %s branch done: the other task SLA and the process SLA are left",
                            history, leftFirst ? "left" : "right")
                    .containsExactly(leftFirst ? at(3) : at(2), at(8));

            complete(id, leftFirst ? "right" : "left");
            assertThat(dues(id)).as("after the join").containsExactly(at(8));

            EngineFixtures.clockAt(T0.plus(Duration.ofHours(8)));
            List<Job> jobs = EngineFixtures.jobs(engine, id);
            jobs.forEach(job -> engine.getManagementService().executeJob(job.getId()));
            assertThat(listener.breaches()).singleElement().satisfies(b -> {
                assertThat(b.scope()).isEqualTo(SlaScope.PROCESS);
                assertThat(b.businessKey()).isEqualTo("J-" + history + leftFirst);
            });
            complete(id, "after");
            assertThat(engine.getManagementService().createJobQuery().count()).isZero();
            EngineFixtures.clockAt(T0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "activity", "audit", "full"})
    void aNonInterruptingEventSubProcessWhoseMainPathEndsFirstKeepsTheProcessSla(String history) {
        engine(history);
        EngineFixtures.deploy(engine, "reply-subprocess");
        String id = EngineFixtures.start(engine, "reply-subprocess", "R-" + history);
        assertThat(dues(id)).containsExactly(at(2), at(8));

        engine.getRuntimeService().correlateMessage("reply");
        assertThat(dues(id))
                .as("the event sub process does not disturb either SLA")
                .containsExactly(at(2), at(8));

        complete(id, "work");
        assertThat(dues(id))
                .as("the main path ended, the sub process task keeps the instance alive")
                .containsExactly(at(8));

        EngineFixtures.clockAt(T0.plus(Duration.ofHours(8)));
        EngineFixtures.jobs(engine, id)
                .forEach(job -> engine.getManagementService().executeJob(job.getId()));
        assertThat(listener.breaches())
                .singleElement()
                .satisfies(b -> assertThat(b.scope()).isEqualTo(SlaScope.PROCESS));
        complete(id, "handleReply");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(engine.getManagementService().createJobQuery().count()).isZero();
    }

    private void migrate(String key, String instance) {
        List<ProcessDefinition> definitions = engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey(key)
                .orderByProcessDefinitionVersion()
                .asc()
                .list();
        assertThat(definitions).hasSize(2);
        var plan = engine.getRuntimeService()
                .createMigrationPlan(
                        definitions.get(0).getId(), definitions.get(1).getId())
                .mapEqualActivities()
                .build();
        engine.getRuntimeService()
                .newMigration(plan)
                .processInstanceIds(instance)
                .execute();
    }

    @Test
    void anInstanceWithTwoActiveForkedTasksMigratesAndBothTaskSlasAndTheProcessSlaStillWork() {
        engine("audit");
        EngineFixtures.deploy(engine, "fork-after-wait");
        String id = EngineFixtures.start(engine, "fork-after-wait", "M-1");
        complete(id, "intake");
        EngineFixtures.deploy(engine, "fork-after-wait");

        migrate("fork-after-wait", id);

        assertThat(dues(id)).containsExactly(at(2), at(3), at(8));
        List<Job> jobs = EngineFixtures.jobs(engine, id);
        ProcessDefinition target = engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("fork-after-wait")
                .latestVersion()
                .singleResult();
        assertThat(jobs.get(0).getProcessDefinitionId())
                .as("the engine moved the task timers to the new definition")
                .isEqualTo(target.getId());
        assertThat(jobs.get(0).getDeploymentId()).isEqualTo(target.getDeploymentId());

        complete(id, "left");
        assertThat(dues(id)).containsExactly(at(3), at(8));
        EngineFixtures.clockAt(T0.plus(Duration.ofHours(3)));
        engine.getManagementService()
                .executeJob(EngineFixtures.jobs(engine, id).get(0).getId());
        assertThat(listener.breaches()).singleElement().satisfies(b -> {
            assertThat(b.slaName()).isEqualTo("right-sla");
            assertThat(b.processDefinitionId()).isEqualTo(target.getId());
        });
    }

    @Test
    void anInstanceInANonInterruptingEventSubProcessMigrates() {
        engine("audit");
        EngineFixtures.deploy(engine, "reply-subprocess");
        String id = EngineFixtures.start(engine, "reply-subprocess", "M-2");
        engine.getRuntimeService().correlateMessage("reply");
        EngineFixtures.deploy(engine, "reply-subprocess");

        migrate("reply-subprocess", id);

        assertThat(dues(id)).containsExactly(at(2), at(8));
        complete(id, "work");
        complete(id, "handleReply");
        assertThat(engine.getManagementService().createJobQuery().count()).isZero();
    }

    @Test
    void aJobExecutorThatIsAwareOfDeploymentsStillRunsBothSlasAfterMigrationAndAfterTheOldDeploymentIsGone() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.addBreachListener(listener);
        StandaloneInMemProcessEngineConfiguration configuration =
                EngineBuilder.configuration(EngineBuilder.newDatabaseUrl(), plugin, "audit");
        DefaultJobExecutor jobExecutor = new DefaultJobExecutor();
        jobExecutor.setWaitTimeInMillis(50);
        jobExecutor.setMaxWait(200);
        configuration.setJobExecutor(jobExecutor);
        configuration.setJobExecutorDeploymentAware(true);
        configuration.setJobExecutorActivate(true);
        engine = configuration.buildProcessEngine();
        EngineFixtures.deploy(engine, "fork-after-wait");
        String oldDeployment = engine.getRepositoryService()
                .createDeploymentQuery()
                .singleResult()
                .getId();
        engine.getManagementService().registerDeploymentForJobExecutor(oldDeployment);
        String id = EngineFixtures.start(engine, "fork-after-wait", "D-1");
        complete(id, "intake");
        EngineFixtures.deploy(engine, "fork-after-wait");
        String newDeployment = engine.getRepositoryService()
                .createDeploymentQuery()
                .orderByDeploymentTime()
                .desc()
                .list()
                .get(0)
                .getId();
        engine.getManagementService().registerDeploymentForJobExecutor(newDeployment);
        migrate("fork-after-wait", id);
        engine.getManagementService().unregisterDeploymentForJobExecutor(oldDeployment);
        engine.getRepositoryService().deleteDeployment(oldDeployment);

        EngineFixtures.clockAt(T0.plus(Duration.ofHours(9)));

        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(listener.breaches())
                        .extracting(SlaBreach::slaName)
                        .containsExactlyInAnyOrder("left-sla", "right-sla", "process"));
    }

    @Test
    void aProcessSlaOfAnInstanceStartedWithoutAnyJobExecutorRegistrationRunsOnADeploymentAwareExecutor() {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.addBreachListener(listener);
        StandaloneInMemProcessEngineConfiguration configuration =
                EngineBuilder.configuration(EngineBuilder.newDatabaseUrl(), plugin, "audit");
        DefaultJobExecutor jobExecutor = new DefaultJobExecutor();
        jobExecutor.setWaitTimeInMillis(50);
        jobExecutor.setMaxWait(200);
        configuration.setJobExecutor(jobExecutor);
        configuration.setJobExecutorDeploymentAware(true);
        configuration.setJobExecutorActivate(true);
        engine = configuration.buildProcessEngine();
        EngineFixtures.deploy(engine, "plain-process-sla");
        engine.getRuntimeService().startProcessInstanceByKey("plain-process-sla", "D-2", Map.of());

        EngineFixtures.clockAt(T0.plus(Duration.ofHours(2)));

        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(listener.breaches())
                        .singleElement()
                        .satisfies(b -> assertThat(b.businessKey()).isEqualTo("D-2")));
    }
}
