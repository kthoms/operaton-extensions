/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static io.github.kthoms.operaton.connector.kubernetesjob.Models.list;
import static io.github.kthoms.operaton.connector.kubernetesjob.Models.map;
import static io.github.kthoms.operaton.connector.kubernetesjob.Models.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.ClusterClients;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.KubernetesJobWorker;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ExternalTaskService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.slf4j.LoggerFactory;

/**
 * The worker under load and under failure, on the real cluster and the embedded engine: the cap on concurrent Jobs,
 * the engine's own variables of a multi-instance step, an engine whose database goes away, a cluster that goes away.
 */
class KubernetesJobResilienceTest extends AbstractClusterEngineTest {

    private static final String TEST_WORKER = "resilience-worker";

    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final Logger workerLogger = (Logger) LoggerFactory.getLogger(KubernetesJobWorker.class);
    private Level before;

    @BeforeEach
    void captureLogAndStopThePluginsWorker() {
        // only the worker of the test serves the topic
        plugin().getWorker().close();
        before = workerLogger.getLevel();
        workerLogger.setLevel(Level.INFO);
        log.start();
        workerLogger.addAppender(log);
    }

    @AfterEach
    void releaseLog() {
        cancelRunningInstances();
        workerLogger.detachAppender(log);
        workerLogger.setLevel(before);
        log.stop();
    }

    private static KubernetesJobSettings settings(int maxConcurrentJobs) {
        KubernetesJobConfig config = ClusterSupport.config();
        config.setWorkerId(TEST_WORKER);
        config.setMaxConcurrentJobs(maxConcurrentJobs);
        return config.resolve();
    }

    private static String[] job(String script, String... more) {
        String[] inputs = {text("image", ClusterSupport.IMAGE), list("command", "sh", "-c"), list("args", script)};
        String[] all = new String[inputs.length + more.length];
        System.arraycopy(inputs, 0, all, 0, inputs.length);
        System.arraycopy(more, 0, all, inputs.length, more.length);
        return all;
    }

    private static String workerOf(ProcessInstance instance) {
        return engine.getExternalTaskService()
                .createExternalTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getWorkerId();
    }

    @Test
    void noMoreJobsThanMaxConcurrentJobsAreRunAndTheOtherTasksStayUnfetched() {
        Models.deploy(engine, "capped", null, job("sleep 6; echo done"));
        try (KubernetesClient client = ClusterClients.create(settings(1));
                KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings(1))) {
            worker.start();
            ProcessInstance first = start("capped");
            await().atMost(WAIT).until(() -> ClusterSupport.jobs().size() == 1);
            ProcessInstance second = start("capped");

            // the second task is not fetched, so no second Job exists, as long as the first Job runs
            await().during(Duration.ofSeconds(3))
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> ClusterSupport.jobs().size() == 1 && workerOf(second) == null);
            assertThat(worker.trackedJobs()).isEqualTo(1);

            // when the first one is over the second gets its turn; both end normally
            assertThat(awaitEnd(first)).isEqualTo("done");
            assertThat(awaitEnd(second)).isEqualTo("done");
            assertThat(historic(first, "kubernetesJobName")).isNotNull();
        }
    }

    @Test
    void aMultiInstanceStepRunsOneJobPerInstanceAndTheEnginesLoopVariablesAreNotRefused() {
        Models.deployMultiInstance(engine, "multi", 2, job("echo hi", text("cleanup", "never")));
        try (KubernetesClient client = ClusterClients.create(settings(4));
                KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings(4))) {
            worker.start();

            ProcessInstance instance = start("multi");

            assertThat(awaitEnd(instance)).isEqualTo("done");
            assertThat(engine.getRuntimeService()
                            .createIncidentQuery()
                            .processInstanceId(instance.getId())
                            .count())
                    .isZero();
            assertThat(ClusterSupport.jobs())
                    .hasSize(2)
                    .extracting(j -> j.getMetadata().getName())
                    .doesNotHaveDuplicates();
            assertThat(ClusterSupport.jobs())
                    .allSatisfy(j -> assertThat(j.getStatus().getSucceeded()).isEqualTo(1));
            assertThat(logged()).noneMatch(m -> m.contains("unknown parameter"));
        }
    }

    @Test
    void aMultiInstanceStepOverACollectionRunsOneJobPerElementAndItsElementVariableIsNotRefused() {
        for (boolean sequential : new boolean[] {false, true}) {
            String key = "collection-" + sequential;
            Models.deployMultiInstanceOver(
                    engine,
                    key,
                    "files",
                    "file",
                    sequential,
                    job("echo \"$GREETING\"", text("cleanup", "never"), map("env", Map.of("GREETING", "${file}"))));
            try (KubernetesClient client = ClusterClients.create(settings(4));
                    KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings(4))) {
                worker.start();

                ProcessInstance instance = engine.getRuntimeService()
                        .startProcessInstanceByKey(key, Map.of("files", new ArrayList<>(List.of("a.csv", "b.csv"))));

                assertThat(awaitEnd(instance)).as(key).isEqualTo("done");
                assertThat(engine.getRuntimeService()
                                .createIncidentQuery()
                                .processInstanceId(instance.getId())
                                .count())
                        .as(key)
                        .isZero();
                assertThat(ClusterSupport.jobs()).as(key).hasSize(2);
                assertThat(ClusterSupport.jobs())
                        .extracting(j -> j.getSpec()
                                .getTemplate()
                                .getSpec()
                                .getContainers()
                                .get(0)
                                .getEnv()
                                .get(0)
                                .getValue())
                        .as(key)
                        .containsExactlyInAnyOrder("a.csv", "b.csv");
            }
            ClusterSupport.deleteAllJobs();
        }
    }

    @Test
    void theElementVariableOfALoopIsNotOnTheExecutionOfTheTaskSoItIsNoUnknownParameter() {
        // documents where the engine puts the loop variables: the task's execution holds the input parameters only
        for (boolean sequential : new boolean[] {false, true}) {
            String key = "collection-probe-" + sequential;
            Models.deployMultiInstanceOver(engine, key, "files", "file", sequential, job("true"));
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(key, Map.of("files", new ArrayList<>(List.of("a"))));

            ExternalTask task = engine.getExternalTaskService()
                    .createExternalTaskQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();

            assertThat(engine.getRuntimeService()
                            .createVariableInstanceQuery()
                            .executionIdIn(task.getExecutionId())
                            .disableCustomObjectDeserialization()
                            .list())
                    .as(key)
                    .extracting(v -> v.getName())
                    .containsExactlyInAnyOrder("image", "command", "args");
        }
    }

    @Test
    void aMisspelledParameterInALoopOverACollectionIsRefused() {
        Models.deployMultiInstanceOver(
                engine, "collection-typo", "files", "file", false, job("true", text("fil", "x")));
        try (KubernetesClient client = ClusterClients.create(settings(4));
                KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings(4))) {
            worker.start();

            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey("collection-typo", Map.of("files", new ArrayList<>(List.of("a"))));

            assertThat(awaitIncident(instance).getIncidentMessage()).contains("unknown parameter(s) [fil]");
        }
    }

    @Test
    void aMisspelledParameterIsStillRefusedByNameInAMultiInstanceStep() {
        Models.deployMultiInstance(engine, "multi-typo", 1, job("true", text("imge", "busybox")));
        try (KubernetesClient client = ClusterClients.create(settings(4));
                KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings(4))) {
            worker.start();

            ProcessInstance instance = start("multi-typo");

            assertThat(awaitIncident(instance).getIncidentMessage()).contains("unknown parameter(s) [imge]");
            assertThat(ClusterSupport.jobs()).isEmpty();
        }
    }

    @Test
    void anEngineWhoseDatabaseIsDownIsReportedOnceInFullNotEveryPollAndRecoveryIsLogged() {
        Models.deploy(engine, "outage", null, job("echo back"));
        AtomicBoolean down = new AtomicBoolean(true);
        AtomicInteger attempts = new AtomicInteger();
        ProcessEngine flaky = flaky(down, attempts);
        KubernetesJobSettings settings = settings(4);
        try (KubernetesClient client = ClusterClients.create(settings);
                KubernetesJobWorker worker = new KubernetesJobWorker(flaky, client, settings)) {
            worker.start();

            // poll-interval is 300 ms: 10 s without backoff are 33 attempts
            await().pollDelay(Duration.ofSeconds(10))
                    .atMost(Duration.ofSeconds(15))
                    .until(() -> true);

            assertThat(attempts.get()).as("attempts in 10 s").isBetween(3, 9);
            List<ILoggingEvent> errors =
                    log.list.stream().filter(e -> e.getLevel() == Level.ERROR).collect(Collectors.toList());
            assertThat(errors).hasSize(1);
            assertThat(errors.get(0).getThrowableProxy()).isNotNull();
            assertThat(errors.get(0).getThrowableProxy().getMessage()).contains("database is down");
            assertThat(log.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN)))
                    .as("nothing but the first failure within the report interval")
                    .hasSize(1);

            // the database is back: the step runs, and the recovery is logged once
            down.set(false);
            ProcessInstance instance = start("outage");
            assertThat(awaitEnd(instance)).isEqualTo("done");
            assertThat(logged())
                    .filteredOn(m -> m.contains("works again after"))
                    .singleElement()
                    .asString()
                    .contains("fetching tasks of topic 'kubernetes-job' works again after");
        }
    }

    @Test
    void aClusterThatGoesAwayWhileAJobRunsLeavesTheStepWaitingAndIsReportedNotSwallowed() {
        Models.deploy(engine, "cluster-gone", null, job("sleep 120"));
        Models.deploy(engine, "cluster-gone-2", null, job("sleep 120"));
        KubernetesJobSettings settings = settings(4);
        KubernetesClient client = ClusterClients.create(settings);
        try (KubernetesJobWorker worker = new KubernetesJobWorker(engine, client, settings)) {
            worker.start();
            ProcessInstance instance = start("cluster-gone");
            start("cluster-gone-2");
            await().atMost(WAIT).until(() -> worker.trackedJobs() == 2);
            List<Job> jobs = ClusterSupport.jobs();

            // the connection to the cluster is gone: the next evaluation of the Job cannot read it
            client.close();

            // every Job's failure is reported on its own, whatever happens to the other Jobs
            for (Job job : jobs) {
                await().atMost(WAIT)
                        .untilAsserted(() -> assertThat(log.list)
                                .anySatisfy(e -> assertThat(e.getFormattedMessage())
                                        .contains(
                                                "Job batch/" + job.getMetadata().getName() + " (task ")
                                        .contains("could not be finished yet; trying again")
                                        .doesNotContain("still could not be finished")));
            }
            // nothing was decided on a guess: the Job is still waited for, the step neither completed nor failed
            assertThat(worker.trackedJobs()).isEqualTo(2);
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceId(instance.getId())
                            .count())
                    .isEqualTo(1);
            assertThat(engine.getRuntimeService()
                            .createIncidentQuery()
                            .processInstanceId(instance.getId())
                            .count())
                    .isZero();
        }
    }

    private List<String> logged() {
        return log.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.toList());
    }

    /** The engine, except that fetching external tasks fails while {@code down} is set (the database is gone). */
    private static ProcessEngine flaky(AtomicBoolean down, AtomicInteger attempts) {
        ExternalTaskService real = engine.getExternalTaskService();
        ExternalTaskService tasks = (ExternalTaskService) Proxy.newProxyInstance(
                ExternalTaskService.class.getClassLoader(), new Class<?>[] {ExternalTaskService.class}, (p, m, a) -> {
                    if (m.getName().equals("fetchAndLock") && down.get()) {
                        attempts.incrementAndGet();
                        throw new IllegalStateException("database is down (simulated by the test)");
                    }
                    return invoke(real, m, a);
                });
        return (ProcessEngine) Proxy.newProxyInstance(
                ProcessEngine.class.getClassLoader(), new Class<?>[] {ProcessEngine.class}, (p, m, a) -> {
                    if (m.getName().equals("getExternalTaskService")) {
                        return tasks;
                    }
                    return invoke(engine, m, a);
                });
    }

    private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
