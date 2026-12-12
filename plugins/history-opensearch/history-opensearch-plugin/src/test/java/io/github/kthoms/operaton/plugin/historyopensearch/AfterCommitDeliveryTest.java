/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.TransactionState;

/**
 * Class-level invariants of the after-commit delivery (issue 127) in both send modes, against a real embedded engine
 * and a stalled cluster (fault injection): the committing thread never waits for OpenSearch, a transaction that
 * cannot be queued is reported, and the throw in that case is explicit about skipping the remaining {@code COMMITTED}
 * listeners.
 */
class AfterCommitDeliveryTest {

    private StubOpenSearch stub;
    private ProcessEngine engine;
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void startStub() throws IOException {
        stub = new StubOpenSearch();
    }

    @AfterEach
    void stop() {
        release.countDown();
        if (engine != null) {
            engine.close();
        }
        stub.close();
    }

    /** The first bulk request is accepted late: it hangs until the test releases it. */
    private void stallTheCluster() {
        stub.onNextBulk(request -> {
            entered.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return StubOpenSearch.accepted(request);
        });
    }

    private HistoryOpenSearchPlugin start(SendMode mode, FailurePolicy policy, int queueCapacity, long sendTimeout) {
        HistoryOpenSearchPlugin plugin = new HistoryOpenSearchPlugin();
        plugin.setUris(List.of(stub.url()));
        plugin.setSendMode(mode);
        plugin.setFailurePolicy(policy);
        plugin.setQueueCapacity(queueCapacity);
        plugin.setFlushIntervalMillis(10);
        plugin.setMaxRetries(0);
        plugin.setSendTimeoutMillis(sendTimeout);
        plugin.setEventTypes(List.of("process-instance"));
        engine = OpenSearchSupport.engine(plugin);
        return plugin;
    }

    /** Starts an instance and registers a COMMITTED listener behind the plugin's own; returns whether it ran. */
    private boolean startWithFollowingListener() {
        AtomicBoolean followingListenerRan = new AtomicBoolean();
        try {
            ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                    .getCommandExecutorTxRequired()
                    .execute(context -> {
                        engine.getRuntimeService().startProcessInstanceByKey("simple");
                        context.getTransactionContext()
                                .addTransactionListener(
                                        TransactionState.COMMITTED, ctx -> followingListenerRan.set(true));
                        return null;
                    });
        } catch (HistoryOpenSearchException e) {
            assertThat(followingListenerRan).isFalse();
            throw e;
        }
        return followingListenerRan.get();
    }

    @ParameterizedTest
    @EnumSource(SendMode.class)
    void theCommittingThreadNeverWaitsForTheCluster(SendMode mode) throws Exception {
        HistoryOpenSearchPlugin plugin = start(mode, FailurePolicy.FAIL, 10, 5000);
        stallTheCluster();

        // returns although the cluster is not answering: a request in the listener would block here until released
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            engine.getRuntimeService().startProcessInstanceByKey("simple");
        });

        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(plugin.getHandler().getIndexedCount()).isZero();

        release.countDown();
        plugin.getHandler().flush(Duration.ofSeconds(10));
        assertThat(plugin.getHandler().getIndexedCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(SendMode.class)
    void aFullQueueRejectsWithFailAndSkipsTheRemainingCommittedListenersExplicitly(SendMode mode) throws Exception {
        HistoryOpenSearchPlugin plugin = start(mode, FailurePolicy.FAIL, 1, 5000);
        stallTheCluster();
        engine.getRuntimeService().startProcessInstanceByKey("simple"); // taken by the stalled writer
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(startWithFollowingListener()).isTrue(); // waits in the queue of 1

        assertThatThrownBy(this::startWithFollowingListener)
                .isInstanceOf(HistoryOpenSearchException.class)
                .hasMessageContaining("were not queued")
                .hasMessageContaining("NOT rolled back")
                .hasMessageContaining("skips the remaining COMMITTED transaction listeners");
        // the command threw after the commit: the engine then fires ROLLED_BACK, which must not discard or recount it
        assertThat(plugin.getHandler().getDiscardedCount()).isZero();
        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(1);
        // the committed process instance is there although the command threw
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(3);
    }

    @ParameterizedTest
    @EnumSource(SendMode.class)
    void aFullQueueIsOnlyLoggedAndCountedWithLogAndCountAndTheRemainingListenersRun(SendMode mode) throws Exception {
        HistoryOpenSearchPlugin plugin = start(mode, FailurePolicy.LOG_AND_COUNT, 1, 5000);
        stallTheCluster();
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        engine.getRuntimeService().startProcessInstanceByKey("simple");

        assertThat(startWithFollowingListener()).isTrue();

        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(SendMode.class)
    void closingReportsTheStalledAndTheQueuedDocumentsInsteadOfLosingThemSilently(SendMode mode) throws Exception {
        HistoryOpenSearchPlugin plugin = start(mode, FailurePolicy.LOG_AND_COUNT, 10, 300);
        stallTheCluster();
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        engine.getRuntimeService().startProcessInstanceByKey("simple"); // queued behind the stalled write

        plugin.close();

        // the interrupted write of the first transaction and the abandoned second one
        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(2);
        assertThat(plugin.getHandler().getIndexedCount()).isZero();
        // abandoned work no longer counts as pending: flush after close returns at once
        plugin.getHandler().flush(Duration.ofSeconds(2));
        // a transaction committed after the close is rejected, logged and counted too
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        assertThat(plugin.getHandler().getFailedCount()).isEqualTo(3);
    }

    @ParameterizedTest
    @EnumSource(SendMode.class)
    void aTransactionLargerThanTheQueueIsAcceptedWhenNothingElseIsQueued(SendMode mode) throws Exception {
        HistoryOpenSearchPlugin plugin = new HistoryOpenSearchPlugin();
        plugin.setUris(List.of(stub.url()));
        plugin.setSendMode(mode);
        plugin.setQueueCapacity(1); // the transaction below has several documents
        plugin.setFlushIntervalMillis(10);
        engine = OpenSearchSupport.engine(plugin);

        // every event type: one transaction produces several documents, more than the whole queue holds
        engine.getRuntimeService().startProcessInstanceByKey("simple");
        plugin.getHandler().flush(Duration.ofSeconds(10));

        assertThat(plugin.getHandler().getFailedCount()).isZero();
        assertThat(plugin.getHandler().getIndexedCount()).isGreaterThan(1);
    }
}
