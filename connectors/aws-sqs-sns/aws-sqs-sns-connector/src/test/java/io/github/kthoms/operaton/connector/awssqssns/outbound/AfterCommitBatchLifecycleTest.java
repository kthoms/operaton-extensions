/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionConfig;
import io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsConnectorPlugin;
import io.github.kthoms.operaton.connector.awssqssns.EngineSupport;
import io.github.kthoms.operaton.connector.awssqssns.LogCapture;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The buffer of {@link AfterCommitBatch} is released whatever happens to the transaction, and a delivery that is not
 * made after the transaction began to commit is never silent.
 */
@Deployment(resources = {"bpmn/sqs-send.bpmn", "bpmn/sqs-send-then-fail.bpmn", "bpmn/listener-then-send.bpmn"})
class AfterCommitBatchLifecycleTest {

    static final String MARK = "life-queue";
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final AwsSqsSnsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static AwsSqsSnsConnectorPlugin plugin() {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint("http://localhost:1");
        config.setRegion("us-east-1");
        config.setAccessKey("test");
        config.setSecretKey("test");
        config.setConnectTimeout(Duration.ofMillis(500));
        AwsSqsSnsConnectorPlugin plugin = new AwsSqsSnsConnectorPlugin();
        plugin.setConnections(Map.of("aws", config));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(OutboundMessage message, AwsDeliveryException failure) {
                FAILED.add(message.destination());
            }

            @Override
            public void onRejected(OutboundMessage message, AwsDeliveryException failure) {
                REJECTED.add(message.destination() + " | " + failure.getMessage());
            }
        });
        return plugin;
    }

    @Test
    void theBufferIsReleasedAfterACommit() {
        RuntimeService runtime = engine.getRuntimeService();

        runtime.startProcessInstanceByKey(
                "sqs-send",
                Variables.putValue("queue", "http://localhost:1/000000000000/life-queue")
                        .putValue("payload", "secret"));

        assertThat(AfterCommitBatch.pending()).isZero();
        assertThat(REJECTED).isEmpty();
        // the command context listener fires before the commit: the delivery must still have been made (here it was
        // handed to the sender thread, which fails against the unreachable server)
        await().atMost(Duration.ofSeconds(30)).until(() -> FAILED.stream().anyMatch(f -> f.contains(MARK)));
    }

    @Test
    void theBufferIsReleasedAfterARollbackAndNothingIsReported() {
        RuntimeService runtime = engine.getRuntimeService();

        try (LogCapture log = new LogCapture()) {
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                            "sqs-send-then-fail",
                            Variables.putValue("queue", "http://localhost:1/000000000000/life-queue")
                                    .putValue("payload", "secret")))
                    .hasMessageContaining("boom");

            assertThat(log.text()).doesNotContain("NOT delivered");
        }
        assertThat(AfterCommitBatch.pending()).isZero();
        assertThat(REJECTED).isEmpty();
    }

    @Test
    void whenAnEarlierListenerThrowsTheUndeliveredSendIsLoggedAndReportedAndTheBufferIsReleased() {
        RuntimeService runtime = engine.getRuntimeService();

        try (LogCapture log = new LogCapture()) {
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                            "listener-then-send",
                            Variables.putValue("queue", "http://localhost:1/000000000000/life-queue")
                                    .putValue("payload", "secret")))
                    .hasStackTraceContaining("earlier COMMITTED listener failed");

            assertThat(log.text())
                    .contains("ERROR")
                    .contains("life-queue")
                    .contains("was NOT delivered")
                    .doesNotContain("secret");
        }
        assertThat(REJECTED).singleElement().asString().contains("life-queue").contains("was not delivered");
        assertThat(AfterCommitBatch.pending()).isZero();
    }

    @Test
    void aFailureHandlerErrorDoesNotSkipTheLaterUndeliveredEntriesOfAnAbandonedCommit() {
        var executor = engine.getProcessEngineConfiguration().getCommandExecutorTxRequired();
        List<String> reported = new CopyOnWriteArrayList<>();

        try (LogCapture log = new LogCapture()) {
            assertThatThrownBy(() -> executor.execute(commandContext -> {
                        commandContext
                                .getTransactionContext()
                                .addTransactionListener(
                                        org.operaton.bpm.engine.impl.cfg.TransactionState.COMMITTED, ctx -> {
                                            throw new IllegalStateException("an earlier listener fails");
                                        });
                        for (String name : List.of("settle-1", "settle-2", "settle-3")) {
                            AfterCommitBatch.add(commandContext, name, () -> {}, reason -> {
                                reported.add(name);
                                if (name.equals("settle-1")) {
                                    // an Error from the handler must not skip the report of the later entries
                                    throw new AssertionError("an Error from the handler");
                                }
                            });
                        }
                        return null;
                    }))
                    .hasMessageContaining("an earlier listener fails");

            assertThat(log.events())
                    .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR
                            && e.getFormattedMessage().contains("was NOT delivered"))
                    .extracting(e -> e.getFormattedMessage())
                    .satisfiesExactly(
                            m -> assertThat(m).contains("settle-1"),
                            m -> assertThat(m).contains("settle-2"),
                            m -> assertThat(m).contains("settle-3"));
            assertThat(log.events())
                    .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR
                            && e.getFormattedMessage().contains("failure handler failed"))
                    .hasSize(1);
        }
        assertThat(reported).containsExactly("settle-1", "settle-2", "settle-3");
        assertThat(AfterCommitBatch.pending()).isZero();
    }

    @Test
    void everyEntryIsDeliveredWhateverAnEarlierOneThrew() {
        List<String> attempted = new CopyOnWriteArrayList<>();
        List<AfterCommitBatch.Entry> entries = List.of(
                entry(attempted, "a", new AssertionError("an Error")),
                entry(attempted, "b", null),
                entry(attempted, "c", new IllegalStateException("a failure")));

        assertThatThrownBy(() -> AfterCommitBatch.deliverAll(entries))
                .isInstanceOf(AssertionError.class)
                .hasMessage("an Error")
                .satisfies(
                        e -> assertThat(e.getSuppressed()).singleElement().isInstanceOf(IllegalStateException.class));
        assertThat(attempted).containsExactly("a", "b", "c");
    }

    @Test
    void aVirtualMachineErrorIsRethrownAfterTheRemainingEntriesWereDelivered() {
        List<String> attempted = new CopyOnWriteArrayList<>();
        List<AfterCommitBatch.Entry> entries = List.of(
                entry(attempted, "a", new IllegalStateException("a failure")),
                entry(attempted, "b", new OutOfMemoryError("no memory")),
                entry(attempted, "c", null));

        assertThatThrownBy(() -> AfterCommitBatch.deliverAll(entries))
                .isInstanceOf(OutOfMemoryError.class)
                .satisfies(
                        e -> assertThat(e.getSuppressed()).singleElement().isInstanceOf(IllegalStateException.class));
        assertThat(attempted).containsExactly("a", "b", "c");
    }

    private static AfterCommitBatch.Entry entry(List<String> attempted, String name, Throwable failure) {
        return new AfterCommitBatch.Entry(
                name,
                () -> {
                    attempted.add(name);
                    if (failure instanceof Error error) {
                        throw error;
                    }
                    if (failure instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                },
                reason -> {});
    }
}
