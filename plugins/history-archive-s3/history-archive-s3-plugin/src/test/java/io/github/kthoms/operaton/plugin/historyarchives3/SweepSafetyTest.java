/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.Sweeper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.AuthorizationException;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.batch.Batch;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.multitenancy.TenantIdProvider;
import org.operaton.bpm.engine.impl.cfg.multitenancy.TenantIdProviderCaseInstanceContext;
import org.operaton.bpm.engine.impl.cfg.multitenancy.TenantIdProviderHistoricDecisionInstanceContext;
import org.operaton.bpm.engine.impl.cfg.multitenancy.TenantIdProviderProcessInstanceContext;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.slf4j.LoggerFactory;

/**
 * The routes by which history could leave the engine without an archive and without anybody noticing:
 * a sweep or archive that only sees what its caller may see, and history cleanup that gets ahead of
 * the sweep. Each is closed and tested on a real embedded engine; no S3 is needed.
 */
class SweepSafetyTest {

    private static final Instant T0 = Instant.parse("2026-03-01T10:00:00Z");

    private final List<TestEngine> engines = new ArrayList<>();

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        engines.forEach(TestEngine::close);
    }

    private TestEngine start(Consumer<HistoryArchiveS3Plugin> configure) {
        return start(configure, configuration -> {});
    }

    private TestEngine start(
            Consumer<HistoryArchiveS3Plugin> configure, Consumer<StandaloneInMemProcessEngineConfiguration> custom) {
        HistoryArchiveS3Plugin plugin = TestEngine.offlinePlugin();
        plugin.setSweepMinAge("PT0S");
        configure.accept(plugin);
        TestEngine engine = TestEngine.start(plugin, custom);
        engines.add(engine);
        return engine;
    }

    private static void now(Instant time) {
        ClockUtil.setCurrentTime(Date.from(time));
    }

    private static String finishAt(TestEngine engine, Instant time) {
        now(time);
        return engine.finishedInstance(Variables.createVariables());
    }

    /** Turns authorization on and authenticates "operator", who may create batches and nothing else. */
    private static void asOperatorWhoMayCreateBatches(TestEngine engine, boolean mayCreateBatches) {
        if (mayCreateBatches) {
            Authorization grant =
                    engine.engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
            grant.setUserId("operator");
            grant.setResource(Resources.BATCH);
            grant.setResourceId(Authorization.ANY);
            grant.addPermission(Permissions.CREATE);
            engine.engine.getAuthorizationService().saveAuthorization(grant);
        }
        ((ProcessEngineConfigurationImpl) engine.engine.getProcessEngineConfiguration()).setAuthorizationEnabled(true);
        // no groups and no tenants: tenant checks hide every instance of a tenant from this user
        engine.engine.getIdentityService().setAuthentication("operator", List.of(), List.of());
    }

    private static void anonymous(TestEngine engine) {
        engine.engine.getIdentityService().clearAuthentication();
        ((ProcessEngineConfigurationImpl) engine.engine.getProcessEngineConfiguration()).setAuthorizationEnabled(false);
    }

    /** Runs the engine's history cleanup now (removal-time based: removes what is due at the clock's time). */
    private static void runHistoryCleanup(TestEngine engine) {
        Job cleanup = engine.engine.getHistoryService().cleanUpHistoryAsync(true);
        engine.engine.getManagementService().executeJob(cleanup.getId());
    }

    private static long historyCount(TestEngine engine, String id) {
        return engine.engine
                .getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(id)
                .count();
    }

    // ---- authorization and tenants -----------------------------------------------------------

    @Test
    void aSweepByAUserWhoMayOnlyCreateBatchesTakesEveryFinishedInstanceOfEveryTenant() throws Exception {
        TestEngine engine = start(plugin -> {});
        engine.deploy("t1");
        String plain = engine.finishedInstance(Variables.createVariables());
        String ofTenant = engine.finishedInstance("t1", Variables.createVariables());
        Thread.sleep(5);
        asOperatorWhoMayCreateBatches(engine, true);
        try {
            var batch = engine.plugin.getArchive().sweep();

            assertThat(batch).as("the sweep of a non-admin user").isPresent();
            anonymous(engine);
            assertThat(engine.idsOf(batch.get())).containsExactlyInAnyOrder(plain, ofTenant);
        } finally {
            anonymous(engine);
        }
    }

    @Test
    void anArchiveRequestByAUserWhoMayOnlyCreateBatchesSelectsEveryMatchingInstance() throws Exception {
        TestEngine engine = start(plugin -> {});
        engine.deploy("t1");
        String plain = engine.finishedInstance(Variables.createVariables());
        String ofTenant = engine.finishedInstance("t1", Variables.createVariables());
        asOperatorWhoMayCreateBatches(engine, true);
        try {
            var batch = engine.plugin
                    .getArchive()
                    .archive(ArchiveRequest.builder()
                            .processDefinitionKeys(List.of("archive-fixture"))
                            .build());

            anonymous(engine);
            assertThat(engine.idsOf(batch.orElseThrow())).containsExactlyInAnyOrder(plain, ofTenant);
        } finally {
            anonymous(engine);
        }
    }

    @Test
    void sweepingArchivingAndArchivingNowNeedThePermissionToCreateBatches() {
        TestEngine engine = start(plugin -> {});
        String id = engine.finishedInstance(Variables.createVariables());
        HistoryArchive archive = engine.plugin.getArchive();
        asOperatorWhoMayCreateBatches(engine, false);
        try {
            assertThatThrownBy(archive::sweep).isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> archive.archive(ArchiveRequest.builder().build()))
                    .isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> archive.archiveNow(id)).isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(archive::acceptCleanupGap).isInstanceOf(AuthorizationException.class);
        } finally {
            anonymous(engine);
        }
        assertThat(archive.sweepCursor()).as("a refused sweep moves nothing").isEmpty();
    }

    // ---- history cleanup ahead of the sweep --------------------------------------------------

    private static final String CLEANUP_INCIDENT = "history-archive-s3-cleanup";

    /** Deploys a process that ends at once, with the given history time to live (ISO, e.g. P1D). */
    private static void deploy(TestEngine engine, String key, String ttl) {
        engine.engine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        key + ".bpmn",
                        Bpmn.createExecutableProcess(key)
                                .operatonHistoryTimeToLiveString(ttl)
                                .startEvent()
                                .endEvent()
                                .done())
                .deploy();
    }

    private static String finish(TestEngine engine, String key, Instant at) {
        now(at);
        return engine.engine.getRuntimeService().startProcessInstanceByKey(key).getId();
    }

    private static List<Incident> cleanupIncidents(TestEngine engine) {
        return engine.engine
                .getRuntimeService()
                .createIncidentQuery()
                .incidentType(CLEANUP_INCIDENT)
                .list();
    }

    @Test
    void historyThatCleanupRemovedWhileTheSweepDidNotRunIsReportedAndTheSweepGoesOn() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        finishAt(engine, T0);
        now(T0.plusSeconds(10));
        archive.sweep().orElseThrow();
        String missed = finishAt(engine, T0.plusSeconds(20));
        // the sweep does not run for two days (the fixture's time to live is one day), the cleanup does
        now(T0.plus(Duration.ofDays(2)));
        runHistoryCleanup(engine);
        assertThat(historyCount(engine, missed)).as("cleanup removed it").isZero();
        String later = finishAt(engine, T0.plus(Duration.ofDays(2)).plusSeconds(5));
        now(T0.plus(Duration.ofDays(2)).plusSeconds(10));

        assertThat(engine.idsOf(archive.sweep().orElseThrow()))
                .as("the sweep goes on")
                .containsExactly(later);

        assertThat(cleanupIncidents(engine)).singleElement().satisfies(incident -> {
            assertThat(incident.getConfiguration()).isEqualTo("sweep-gap");
            assertThat(incident.getIncidentMessage())
                    .contains("History cleanup may have removed process instances before the archive sweep")
                    .contains("previous sweep ran at " + T0.plusSeconds(10))
                    .contains("P1D")
                    .contains("acceptCleanupGap");
        });
        archive.sweep();
        assertThat(cleanupIncidents(engine)).as("reported once").hasSize(1);

        assertThat(archive.acceptCleanupGap()).isEqualTo(1);
        assertThat(cleanupIncidents(engine)).isEmpty();
    }

    @Test
    void aScheduledSweepThatResumesAfterAPauseReportsTheGapAndKeepsItsChain() {
        TestEngine engine = start(plugin -> plugin.setSweepInterval("PT1H"));
        var management = engine.engine.getManagementService();
        finishAt(engine, T0);
        now(T0.plusSeconds(10));
        management.executeJob(engine.sweepTimers().get(0).getId());
        finishAt(engine, T0.plusSeconds(20));
        // the next timer is not run for two days (a paused chain, a stopped job executor); cleanup runs
        now(T0.plus(Duration.ofDays(2)));
        runHistoryCleanup(engine);

        management.executeJob(engine.sweepTimers().get(0).getId());

        assertThat(cleanupIncidents(engine))
                .singleElement()
                .satisfies(incident -> assertThat(incident.getConfiguration()).isEqualTo("sweep-gap"));
        assertThat(engine.sweepTimers()).as("the chain goes on").singleElement();
    }

    @Test
    void theFirstSweepTakesWhatIsThereAndOnlyLogsWhatWasDueBeforeIt() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        String old = finishAt(engine, T0);
        now(T0.plus(Duration.ofDays(3)));

        assertThat(engine.idsOf(archive.sweep().orElseThrow())).containsExactly(old);
        assertThat(cleanupIncidents(engine)).as("the first sweep logs").isEmpty();
        assertThat(engine.engine.getManagementService().getProperties()).containsKey(Sweeper.INITIALIZED_PROPERTY);
    }

    @Test
    void aBacklogWithALongTimeToLiveDoesNotStarveInstancesThatAreCleanedSoon() {
        TestEngine engine = start(plugin -> {
            plugin.setSweepMaxInstances(2);
            plugin.setSweepInterval("PT12H"); // lookahead 24 h
        });
        deploy(engine, "long-lived", "P365D");
        deploy(engine, "short-lived", "P1D");
        HistoryArchive archive = engine.plugin.getArchive();
        List<String> longs = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            longs.add(finish(engine, "long-lived", T0.plusSeconds(i)));
        }
        List<String> shorts = new ArrayList<>();
        for (int i = 3; i < 6; i++) {
            shorts.add(finish(engine, "short-lived", T0.plusSeconds(i)));
        }
        now(T0.plus(Duration.ofHours(1)));

        List<String> first = engine.idsOf(archive.sweep().orElseThrow());

        assertThat(first)
                .as("two of the backlog by end time, and the two most urgent by removal time")
                .containsExactlyInAnyOrder(longs.get(0), longs.get(1), shorts.get(0), shorts.get(1));

        now(T0.plus(Duration.ofHours(2)));
        List<String> second = engine.idsOf(archive.sweep().orElseThrow());

        assertThat(second).as("the next urgent one, not again the ones taken").contains(shorts.get(2));
        assertThat(second).doesNotContain(shorts.get(0), shorts.get(1));

        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        for (int i = 0; i < 10; i++) {
            now(T0.plus(Duration.ofHours(3 + i)));
            archive.sweep().ifPresent(batch -> all.addAll(engine.idsOf(batch)));
        }
        assertThat(all).containsAll(longs).containsAll(shorts);
        assertThat(cleanupIncidents(engine)).as("nothing was at risk").isEmpty();
    }

    @Test
    void anInstanceLeftBehindWhoseRemovalTimePassesBeforeTheNextSweepIsReported() {
        TestEngine engine = start(plugin -> {
            plugin.setSweepMaxInstances(2);
            plugin.setSweepInterval("PT12H"); // lookahead 24 h
        });
        deploy(engine, "long-lived", "P365D");
        deploy(engine, "short-lived", "P1D");
        HistoryArchive archive = engine.plugin.getArchive();
        for (int i = 0; i < 3; i++) {
            finish(engine, "long-lived", T0.plusSeconds(i));
        }
        for (int i = 3; i < 6; i++) {
            finish(engine, "short-lived", T0.plusSeconds(i));
        }
        now(T0.plus(Duration.ofHours(1)));
        archive.sweep(); // takes two shorts by removal time, leaves the third (removal T0 + 1 day + 5 s)

        // the next sweep comes within the lookahead, but after the third short's removal time
        now(T0.plus(Duration.ofDays(1)).plusSeconds(10));
        archive.sweep();

        assertThat(cleanupIncidents(engine))
                .filteredOn(incident -> "sweep-gap".equals(incident.getConfiguration()))
                .singleElement()
                .satisfies(incident -> assertThat(incident.getIncidentMessage())
                        .contains("left for later have removal times from "
                                + T0.plus(Duration.ofDays(1)).plusSeconds(5)));
        assertThat(cleanupIncidents(engine))
                .as("the third short is still there, due, and taken now")
                .anySatisfy(incident -> assertThat(incident.getConfiguration()).startsWith("removal-due:short-lived"));
    }

    @Test
    void aDefinitionWhoseHistoryIsRemovedAtOnceDoesNotStopTheSweepAndIsReportedOnce() {
        TestEngine engine = start(plugin -> {});
        deploy(engine, "ephemeral", "P0D");
        HistoryArchive archive = engine.plugin.getArchive();
        now(T0);
        archive.sweep(); // the first sweep
        String a = finish(engine, "ephemeral", T0.plusSeconds(10));
        now(T0.plusSeconds(20));

        assertThat(engine.idsOf(archive.sweep().orElseThrow())).containsExactly(a);
        String b = finish(engine, "ephemeral", T0.plusSeconds(30));
        now(T0.plusSeconds(40));
        assertThat(engine.idsOf(archive.sweep().orElseThrow())).containsExactly(b);

        assertThat(cleanupIncidents(engine)).singleElement().satisfies(incident -> {
            assertThat(incident.getConfiguration()).startsWith("removal-due:");
            assertThat(incident.getConfiguration()).contains("ephemeral");
            assertThat(incident.getProcessDefinitionId())
                    .as("no reference that would block deleting the definition")
                    .isNull();
            assertThat(incident.getIncidentMessage()).contains("were due for history cleanup already");
        });
    }

    @Test
    void anOpenCleanupIncidentDoesNotBlockDeletingTheDeploymentOfItsDefinition() {
        TestEngine engine = start(plugin -> {});
        String deployment = engine.engine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "ephemeral.bpmn",
                        Bpmn.createExecutableProcess("ephemeral")
                                .operatonHistoryTimeToLiveString("P0D")
                                .startEvent()
                                .endEvent()
                                .done())
                .deploy()
                .getId();
        HistoryArchive archive = engine.plugin.getArchive();
        now(T0);
        archive.sweep(); // the first sweep
        finish(engine, "ephemeral", T0.plusSeconds(10));
        now(T0.plusSeconds(20));
        archive.sweep();
        assertThat(cleanupIncidents(engine)).hasSize(1);

        engine.engine.getRepositoryService().deleteDeployment(deployment, true);

        assertThat(engine.engine
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .processDefinitionKey("ephemeral")
                        .count())
                .isZero();
        assertThat(cleanupIncidents(engine))
                .as("the report stays until acknowledged")
                .hasSize(1);
    }

    @Test
    void aShortTimeToLiveIsWarnedAboutAtStartAndWhenDeployedLaterOncePerDefinition() {
        Logger sweeperLog = (Logger) LoggerFactory.getLogger(Sweeper.class);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        sweeperLog.addAppender(log);
        try {
            TestEngine first = start(plugin -> {});
            deploy(first, "ephemeral", "P0D");
            String jdbcUrl =
                    ((ProcessEngineConfigurationImpl) first.engine.getProcessEngineConfiguration()).getJdbcUrl();

            TestEngine second = start(
                    plugin -> plugin.setSweepInterval("PT1H"), configuration -> configuration.setJdbcUrl(jdbcUrl));
            assertThat(warnings(log, "ephemeral")).as("at start, P0D included").isEqualTo(1);

            deploy(second, "brief", "P0D");
            now(T0);
            second.plugin.getArchive().sweep();
            second.plugin.getArchive().sweep();

            assertThat(warnings(log, "'brief'"))
                    .as("deployed later, warned once")
                    .isEqualTo(1);
            assertThat(warnings(log, "'ephemeral'")).as("not again").isEqualTo(1);
        } finally {
            sweeperLog.detachAppender(log);
        }
    }

    private static long warnings(ListAppender<ILoggingEvent> log, String text) {
        return log.list.stream()
                .filter(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("history time to live P0D")
                        && event.getFormattedMessage().contains(text))
                .count();
    }

    @Test
    void aChildCarriesTheRemovalTimeOfItsRootAndALateSweepReportsItsRemoval() {
        TestEngine engine = start(plugin -> plugin.setSweepProcessDefinitionKeys("child"));
        deploy(engine, "child", "P30D");
        engine.engine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "root.bpmn",
                        Bpmn.createExecutableProcess("root")
                                .operatonHistoryTimeToLiveString("P1D")
                                .startEvent()
                                .callActivity()
                                .calledElement("child")
                                .endEvent()
                                .done())
                .deploy();
        HistoryArchive archive = engine.plugin.getArchive();
        now(T0);
        archive.sweep(); // the first sweep
        String root = finish(engine, "root", T0.plusSeconds(10));
        String child = engine.engine
                .getHistoryService()
                .createHistoricProcessInstanceQuery()
                .superProcessInstanceId(root)
                .singleResult()
                .getId();
        assertThat(engine.engine
                        .getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(child)
                        .singleResult()
                        .getRemovalTime())
                .as("the root's time to live decides")
                .isEqualTo(Date.from(T0.plusSeconds(10).plus(Duration.ofDays(1))));

        // a late sweep: cleanup removed the child (on its root's time to live) before the sweep came
        now(T0.plus(Duration.ofDays(2)));
        runHistoryCleanup(engine);
        assertThat(historyCount(engine, child)).isZero();
        archive.sweep();

        assertThat(cleanupIncidents(engine))
                .singleElement()
                .satisfies(incident -> assertThat(incident.getIncidentMessage()).contains("P1D"));
    }

    @Test
    void anOnTimeSweepTakesTheChildBeforeItsRootsRemovalTime() {
        TestEngine engine = start(plugin -> plugin.setSweepProcessDefinitionKeys("child"));
        deploy(engine, "child", "P30D");
        engine.engine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "root.bpmn",
                        Bpmn.createExecutableProcess("root")
                                .operatonHistoryTimeToLiveString("P1D")
                                .startEvent()
                                .callActivity()
                                .calledElement("child")
                                .endEvent()
                                .done())
                .deploy();
        String root = finish(engine, "root", T0);
        now(T0.plusSeconds(10));

        Batch batch = engine.plugin.getArchive().sweep().orElseThrow();

        assertThat(engine.idsOf(batch))
                .singleElement()
                .isEqualTo(engine.engine
                        .getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .superProcessInstanceId(root)
                        .singleResult()
                        .getId());
    }

    @Test
    void aTenantFilterTakesTheInstancesThatASharedDefinitionGetsForTheTenant() {
        TestEngine engine = start(
                plugin -> plugin.setSweepTenantIds("t1"),
                configuration -> configuration.setTenantIdProvider(new TenantIdProvider() {
                    @Override
                    public String provideTenantIdForProcessInstance(TenantIdProviderProcessInstanceContext context) {
                        return "shared-for-t1"
                                        .equals(context.getProcessDefinition().getKey())
                                ? "t1"
                                : null;
                    }

                    @Override
                    public String provideTenantIdForCaseInstance(TenantIdProviderCaseInstanceContext context) {
                        return null;
                    }

                    @Override
                    public String provideTenantIdForHistoricDecisionInstance(
                            TenantIdProviderHistoricDecisionInstanceContext context) {
                        return null;
                    }
                }));
        deploy(engine, "shared-for-t1", "P1D"); // a deployment without tenant
        String id = finish(engine, "shared-for-t1", T0);
        now(T0.plusSeconds(10));

        assertThat(engine.idsOf(engine.plugin.getArchive().sweep().orElseThrow()))
                .containsExactly(id);
    }

    @Test
    void aCursorThatDisappearsAfterTheSweepRanStopsTheSweep() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        now(T0);
        archive.sweep();
        engine.engine.getManagementService().deleteProperty(Sweeper.CURSOR_PROPERTY);

        assertThatThrownBy(archive::sweep)
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining(Sweeper.CURSOR_PROPERTY + " is missing")
                .hasMessageContaining("resetSweepCursor");

        archive.resetSweepCursor(T0);
        assertThat(archive.sweep()).isEmpty();
    }

    @Test
    void theEndTimeBasedCleanupStrategyRefusesTheSweepButNotExplicitArchiving() {
        assertThatThrownBy(() -> start(
                        plugin -> plugin.setSweepInterval("PT1H"),
                        configuration -> configuration.setHistoryCleanupStrategy("endTimeBased")))
                .hasStackTraceContaining("needs the engine's removal-time based history cleanup");

        TestEngine engine =
                start(plugin -> {}, configuration -> configuration.setHistoryCleanupStrategy("endTimeBased"));
        String id = engine.finishedInstance(Variables.createVariables());
        assertThatThrownBy(() -> engine.plugin.getArchive().sweep())
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("endTimeBased");
        assertThat(engine.idsOf(engine.plugin
                        .getArchive()
                        .archive(ArchiveRequest.builder()
                                .processInstanceIds(List.of(id))
                                .build())
                        .orElseThrow()))
                .containsExactly(id);
    }

    @Test
    void aLongCadenceForTheTimeToLiveOnlyWarns() {
        TestEngine first = start(plugin -> {}); // deploys the fixture, time to live one day
        String jdbcUrl = ((ProcessEngineConfigurationImpl) first.engine.getProcessEngineConfiguration()).getJdbcUrl();

        TestEngine second =
                start(plugin -> plugin.setSweepInterval("PT13H"), configuration -> configuration.setJdbcUrl(jdbcUrl));

        assertThat(second.sweepTimers()).hasSize(1);
    }
}
