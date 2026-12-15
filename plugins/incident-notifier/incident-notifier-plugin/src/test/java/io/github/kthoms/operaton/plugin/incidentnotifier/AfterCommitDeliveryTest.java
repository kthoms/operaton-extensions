/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.incidentnotifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.incident.IncidentContext;
import org.operaton.bpm.engine.impl.incident.IncidentHandler;
import org.operaton.bpm.engine.runtime.Incident;

/**
 * Class-level invariants of the after-commit delivery (issue 127), against a real embedded engine: the committing
 * thread never waits for a channel, a failure to hand an incident over never skips the remaining {@code COMMITTED}
 * listeners, and shutdown reports what it abandons.
 */
class AfterCommitDeliveryTest {

    /** A destination that does not answer: send blocks until released (or interrupted). */
    static final class StalledChannel implements NotificationChannel {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public String name() {
            return "stalled";
        }

        @Override
        public void send(IncidentDigest digest) throws Exception {
            entered.countDown();
            if (!release.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test channel never released");
            }
        }
    }

    /** Wires the notifying handler with the given sink, and an outer handler whose COMMITTED listener runs after it. */
    static final class WiringPlugin extends AbstractProcessEnginePlugin {
        final NotificationStatistics statistics;
        final AtomicBoolean followingListenerRan = new AtomicBoolean();
        private final Consumer<IncidentInfo> sink;

        WiringPlugin(Consumer<IncidentInfo> sink, NotificationStatistics statistics) {
            this.sink = sink;
            this.statistics = statistics;
        }

        @Override
        public void postInit(ProcessEngineConfigurationImpl configuration) {
            IncidentHandler existing = configuration.getIncidentHandlers().get("failedJob");
            IncidentHandler notifying = new IncidentNotifyingHandler(
                    existing, "", "incidentNotificationReceiver", "incidentNotificationCc", sink, statistics);
            IncidentHandler outer = new IncidentHandler() {
                @Override
                public String getIncidentHandlerType() {
                    return notifying.getIncidentHandlerType();
                }

                @Override
                public Incident handleIncident(IncidentContext context, String message) {
                    Incident incident = notifying.handleIncident(context, message);
                    Context.getCommandContext()
                            .getTransactionContext()
                            .addTransactionListener(TransactionState.COMMITTED, ctx -> followingListenerRan.set(true));
                    return incident;
                }

                @Override
                public void resolveIncident(IncidentContext context) {
                    notifying.resolveIncident(context);
                }

                @Override
                public void deleteIncident(IncidentContext context) {
                    notifying.deleteIncident(context);
                }
            };
            configuration.getIncidentHandlers().put("failedJob", outer);
        }
    }

    private ProcessEngine engine;
    private StalledChannel channel;

    @AfterEach
    void close() {
        if (channel != null) {
            channel.release.countDown();
        }
        if (engine != null) {
            EngineFixtures.cleanUp(engine);
            engine.close();
        }
    }

    private void start(WiringPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName("ac-" + UUID.randomUUID());
        cfg.setJdbcUrl("jdbc:h2:mem:ac" + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.getProcessEnginePlugins().add(plugin);
        engine = cfg.buildProcessEngine();
    }

    private void failOnce(String key) {
        EngineFixtures.deployFailingJobProcess(engine, key);
        EngineFixtures.startAndFail(engine, key, null, java.util.Map.of());
    }

    @Test
    void theCommittingThreadNeverWaitsForTheChannel() throws Exception {
        channel = new StalledChannel();
        NotificationStatistics statistics = new NotificationStatistics();
        IncidentDispatcher dispatcher = new IncidentDispatcher(List.of(channel), 0, 10, 1, statistics);
        WiringPlugin plugin = new WiringPlugin(dispatcher::submit, statistics);
        start(plugin);

        // returns although the channel is stalled: a delivery inside the listener would block here until released
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(10), () -> failOnce("stall"));

        assertThat(channel.entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isEqualTo(1);
        assertThat(plugin.followingListenerRan).isTrue();
        assertThat(statistics.digestsSent("stalled")).isZero();
        channel.release.countDown();
        await().untilAsserted(
                        () -> assertThat(statistics.digestsSent("stalled")).isEqualTo(1));
        dispatcher.close();
    }

    @Test
    void aSinkThatThrowsIsCountedAndLoggedAndNeverSkipsTheRemainingCommittedListeners() {
        NotificationStatistics statistics = new NotificationStatistics();
        WiringPlugin plugin = new WiringPlugin(
                info -> {
                    throw new IllegalStateException("sink broke");
                },
                statistics);
        start(plugin);

        failOnce("sinkbroke");

        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isEqualTo(1);
        assertThat(statistics.incidentsDropped()).isEqualTo(1);
        assertThat(plugin.followingListenerRan).isTrue();
    }

    @Test
    void closingReportsTheStalledAndTheQueuedDigestsInsteadOfLosingThemSilently() throws Exception {
        channel = new StalledChannel();
        NotificationStatistics statistics = new NotificationStatistics();
        IncidentDispatcher dispatcher = new IncidentDispatcher(List.of(channel), 0, 10, 1, statistics, 300);
        start(new WiringPlugin(dispatcher::submit, statistics));
        failOnce("close-a");
        assertThat(channel.entered.await(10, TimeUnit.SECONDS)).isTrue();
        failOnce("close-b"); // queued behind the stalled delivery

        dispatcher.close();

        // the interrupted delivery of the first incident is a channel failure, the abandoned queued second one is
        // dropped
        assertThat(statistics.digestsFailed("stalled")).isEqualTo(1);
        assertThat(statistics.incidentsDropped()).isEqualTo(1);
    }
}
