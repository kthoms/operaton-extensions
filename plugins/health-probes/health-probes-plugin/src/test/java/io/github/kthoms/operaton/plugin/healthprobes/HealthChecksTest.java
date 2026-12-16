/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The four checks against real embedded engines. */
class HealthChecksTest {

    private ProcessEngine engine;
    private BlockingDataSource blocking;

    @AfterEach
    void tearDown() {
        if (blocking != null) {
            blocking.unblock();
        }
        if (engine != null) {
            engine.close();
        }
    }

    private void deploy(String resource) {
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource(resource)
                .deploy();
    }

    /** Starts one instance of the async process and returns its job. */
    private Job startAsyncJob() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("async-process");
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private void failJobs(int count) {
        for (int i = 0; i < count; i++) {
            Job job = startAsyncJob();
            engine.getManagementService().setJobRetries(job.getId(), 0);
        }
    }

    @Test
    void aHealthyEngineIsUpOnEveryCheck() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        engine = TestEngines.build(plugin, true);

        List<CheckResult> results = plugin.getHealthChecks().checkAll();

        assertThat(results)
                .extracting(CheckResult::name)
                .containsExactly("jobExecutor", "database", "deployments", "failedJobs");
        assertThat(results).allSatisfy(result -> assertThat(result.status()).isEqualTo(HealthStatus.UP));
        assertThat(results)
                .extracting(CheckResult::detail)
                .containsExactly(
                        "job executor is active",
                        "the engine's database answered a query ("
                                + engine.getManagementService().getProperties().size() + " engine properties)",
                        "0 deployments loaded, 0 required process definition key(s) present",
                        "0 jobs without retries left (threshold 100)");
    }

    @Test
    void theJobExecutorCheckFollowsTheExecutor() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        engine = TestEngines.build(plugin, true);
        HealthChecks checks = plugin.getHealthChecks();
        var executor = ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine)
                .getProcessEngineConfiguration()
                .getJobExecutor();
        assertThat(checks.check("jobExecutor").status()).isEqualTo(HealthStatus.UP);

        executor.shutdown();
        CheckResult stopped = checks.check("jobExecutor");
        assertThat(stopped.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(stopped.detail()).isEqualTo("job executor is stopped");

        executor.start();
        assertThat(checks.check("jobExecutor").status()).isEqualTo(HealthStatus.UP);
    }

    @Test
    void theExecutorIsRequiredOnlyWhereTheEngineIsConfiguredToRunJobsUnlessSetExplicitly() {
        HealthProbesPlugin auto = TestEngines.plugin();
        engine = TestEngines.build(auto, false);

        CheckResult notRequired = auto.getHealthChecks().check("jobExecutor");

        assertThat(notRequired.status()).isEqualTo(HealthStatus.UP);
        assertThat(notRequired.detail()).contains("jobExecutorRequired=false");
        engine.close();

        HealthProbesPlugin explicit = TestEngines.plugin();
        explicit.setJobExecutorRequired(true);
        engine = TestEngines.build(explicit, false);

        CheckResult down = explicit.getHealthChecks().check("jobExecutor");

        assertThat(down.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(down.detail()).isEqualTo("job executor is stopped");
        engine.close();

        HealthProbesPlugin forcedOff = TestEngines.plugin();
        forcedOff.setJobExecutorRequired(false);
        engine = TestEngines.build(forcedOff, true);

        assertThat(forcedOff.getHealthChecks().check("jobExecutor").detail()).contains("jobExecutorRequired=false");
    }

    @Test
    void aDeadAcquisitionThreadMakesTheCheckDownWhileTheExecutorStillClaimsToBeActive() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        engine = TestEngines.build(plugin, true);
        HealthChecks checks = plugin.getHealthChecks();
        var executor = ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine)
                .getProcessEngineConfiguration()
                .getJobExecutor();
        assertThat(checks.check("jobExecutor").status()).isEqualTo(HealthStatus.UP);

        executor.getAcquireJobsRunnable().stop();
        try {
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                CheckResult result = checks.check("jobExecutor");
                assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
                assertThat(result.detail()).isEqualTo("job executor is active but its acquisition thread is not alive");
            });
            assertThat(executor.isActive())
                    .as("the executor itself still reports active")
                    .isTrue();
        } finally {
            executor.shutdown();
            executor.start();
        }
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(
                        () -> assertThat(checks.check("jobExecutor").status()).isEqualTo(HealthStatus.UP));
    }

    @Test
    void afterTheEngineIsClosedTheChecksAreDownWithoutQueriesAndTheThreadsEnd() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        engine = TestEngines.build(plugin, false);
        HealthChecks checks = plugin.getHealthChecks();
        assertThat(checks.check("database").status()).isEqualTo(HealthStatus.UP);
        String prefix = "operaton-health-probes-" + engine.getName() + "-";
        assertThat(threads(prefix)).isPositive();

        engine.close();
        engine = null;
        CheckResult closed = checks.check("database");

        assertThat(closed.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(closed.detail()).isEqualTo("the process engine is closed");
        assertThat(checks.checkAll()).allSatisfy(r -> assertThat(r.detail()).isEqualTo("the process engine is closed"));
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(threads(prefix)).isZero());
    }

    private static long threads(String prefix) {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith(prefix))
                .count();
    }

    @Test
    void theFailedJobsCheckIsCachedForTheConfiguredTimeAndFreshWithoutIt() {
        HealthProbesPlugin cached = new HealthProbesPlugin();
        cached.setCacheTtlMillis(60_000);
        cached.setFailedJobThreshold(0);
        engine = TestEngines.build(cached, false);
        deploy("processes/async-process.bpmn20.xml");
        assertThat(cached.getHealthChecks().check("failedJobs").status()).isEqualTo(HealthStatus.UP);

        failJobs(1);

        assertThat(cached.getHealthChecks().check("failedJobs").status())
                .as("served from the cache")
                .isEqualTo(HealthStatus.UP);
        engine.close();

        HealthProbesPlugin fresh = TestEngines.plugin();
        fresh.setFailedJobThreshold(0);
        engine = TestEngines.build(fresh, false);
        deploy("processes/async-process.bpmn20.xml");
        assertThat(fresh.getHealthChecks().check("failedJobs").status()).isEqualTo(HealthStatus.UP);

        failJobs(1);

        assertThat(fresh.getHealthChecks().check("failedJobs").status()).isEqualTo(HealthStatus.DOWN);
    }

    @Test
    void aGroupOfStalledDatabaseChecksAnswersWithinOneTimeoutNotTheirSum() {
        blocking = new BlockingDataSource("jdbc:h2:mem:health-probes-group;DB_CLOSE_DELAY=-1");
        HealthProbesPlugin plugin = TestEngines.plugin();
        plugin.setDatabaseTimeoutMillis(500);
        plugin.setJobExecutorRequired(false);
        engine = TestEngines.build(plugin, blocking);
        HealthChecks checks = plugin.getHealthChecks();
        blocking.block();

        long start = System.nanoTime();
        checks.prefetch(List.of("database", "deployments", "failedJobs"));
        List<CheckResult> sequential =
                List.of(checks.check("database"), checks.check("deployments"), checks.check("failedJobs"));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(sequential).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(HealthStatus.DOWN);
            assertThat(r.detail()).isEqualTo("timed out after 500 ms");
        });
        assertThat(elapsed).as("three checks, one 500 ms bound").isLessThan(Duration.ofMillis(1400));
    }

    @Test
    void theDatabaseCheckTimesOutOnADatabaseThatDoesNotAnswer() {
        blocking = new BlockingDataSource("jdbc:h2:mem:health-probes-blocking;DB_CLOSE_DELAY=-1");
        HealthProbesPlugin plugin = TestEngines.plugin();
        plugin.setDatabaseTimeoutMillis(300);
        plugin.setJobExecutorRequired(false);
        engine = TestEngines.build(plugin, blocking);
        HealthChecks checks = plugin.getHealthChecks();
        assertThat(checks.check("database").status()).isEqualTo(HealthStatus.UP);

        blocking.block();
        long start = System.nanoTime();
        CheckResult result = checks.check("database");
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(result.detail()).isEqualTo("timed out after 300 ms");
        assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
        assertThat(checks.check("jobExecutor").status())
                .as("checks do not depend on each other")
                .isEqualTo(HealthStatus.UP);

        for (int i = 0; i < 5; i++) {
            assertThat(checks.checkAll())
                    .filteredOn(r -> !r.name().equals("jobExecutor"))
                    .allSatisfy(r -> assertThat(r.status()).isEqualTo(HealthStatus.DOWN));
        }
        assertThat(probeThreads())
                .as("a stalled database holds at most one thread per check")
                .isLessThanOrEqualTo(4);

        blocking.unblock();
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(checks.check("database").status()).isEqualTo(HealthStatus.UP));
    }

    private long probeThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith("operaton-health-probes-" + engine.getName() + "-"))
                .count();
    }

    @Test
    void theDatabaseCheckIsDownWhenTheDatabaseIsGone() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        engine = TestEngines.build(plugin, false);
        engine.getManagementService().getProperties();
        var configuration = ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine).getProcessEngineConfiguration();
        try (var connection = configuration.getDataSource().getConnection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE ACT_GE_PROPERTY CASCADE");
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("could not break the test database", e);
        }

        CheckResult result = plugin.getHealthChecks().check("database");

        assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(result.detail()).startsWith("check failed: ");
    }

    @Test
    void failedJobsAreCountedAgainstTheThresholdAtTheBoundary() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        plugin.setFailedJobThreshold(2);
        engine = TestEngines.build(plugin, false);
        deploy("processes/async-process.bpmn20.xml");
        HealthChecks checks = plugin.getHealthChecks();

        assertThat(checks.check("failedJobs").status()).isEqualTo(HealthStatus.UP);

        failJobs(1);
        assertThat(checks.check("failedJobs").detail()).isEqualTo("1 jobs without retries left (threshold 2)");
        assertThat(checks.check("failedJobs").status()).isEqualTo(HealthStatus.UP);

        failJobs(1);
        assertThat(checks.check("failedJobs").status()).as("at the threshold").isEqualTo(HealthStatus.UP);

        failJobs(1);
        CheckResult over = checks.check("failedJobs");
        assertThat(over.status()).as("above the threshold").isEqualTo(HealthStatus.DOWN);
        assertThat(over.detail()).isEqualTo("more than 2 jobs without retries left (threshold 2)");
    }

    @Test
    void aThresholdOfZeroFailsOnTheFirstFailedJob() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        plugin.setFailedJobThreshold(0);
        engine = TestEngines.build(plugin, false);
        deploy("processes/async-process.bpmn20.xml");
        HealthChecks checks = plugin.getHealthChecks();
        assertThat(checks.check("failedJobs").status()).isEqualTo(HealthStatus.UP);

        failJobs(1);

        assertThat(checks.check("failedJobs").status()).isEqualTo(HealthStatus.DOWN);
    }

    @Test
    void theDeploymentsCheckRequiresTheConfiguredDeploymentsAndKeys() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        plugin.setMinimumDeployments(2);
        plugin.setRequiredProcessDefinitionKeys(List.of("wait-process", "async-process"));
        engine = TestEngines.build(plugin, false);
        HealthChecks checks = plugin.getHealthChecks();

        CheckResult none = checks.check("deployments");
        assertThat(none.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(none.detail())
                .isEqualTo(
                        "0 deployments loaded, at least 2 required; no process definition for key(s) [wait-process, async-process]");

        deploy("processes/wait-process.bpmn20.xml");
        CheckResult one = checks.check("deployments");
        assertThat(one.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(one.detail())
                .isEqualTo(
                        "1 deployments loaded, at least 2 required; no process definition for key(s) [async-process]");

        deploy("processes/async-process.bpmn20.xml");
        CheckResult all = checks.check("deployments");
        assertThat(all.status()).isEqualTo(HealthStatus.UP);
        assertThat(all.detail()).isEqualTo("2 deployments loaded, 2 required process definition key(s) present");
    }

    @Test
    void anUnknownCheckNameIsRefusedListingTheKnownOnes() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        engine = TestEngines.build(plugin, false);

        assertThatThrownBy(() -> plugin.getHealthChecks().check("nope"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown health check 'nope'")
                .hasMessageContaining("jobExecutor")
                .hasMessageContaining("failedJobs");
        assertThat(plugin.getHealthChecks().names()).isEqualTo(HealthChecks.NAMES);
    }

    @Test
    void afterCloseTheChecksReportDownAndCloseIsIdempotent() {
        HealthProbesPlugin plugin = TestEngines.plugin();
        engine = TestEngines.build(plugin, false);
        HealthChecks checks = plugin.getHealthChecks();

        plugin.close();
        plugin.close();

        CheckResult result = checks.check("database");
        assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(result.detail()).contains("closed");
    }
}
