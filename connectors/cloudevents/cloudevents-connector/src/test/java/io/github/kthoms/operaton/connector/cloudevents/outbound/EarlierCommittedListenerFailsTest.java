/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import io.github.kthoms.operaton.connector.cloudevents.LogCapture;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Another {@code COMMITTED} listener, registered before ours, throws: the engine fires no further listener, the commit
 * stays. The events must not vanish silently, and the buffer must not outlive the command.
 */
@Deployment(resources = "bpmn/emit.bpmn")
class EarlierCommittedListenerFailsTest {

    private static final List<String> REJECTED = new CopyOnWriteArrayList<>();

    /** Accepts connections and never answers: a send to it occupies its sender thread until the request times out. */
    private static final ServerSocket STUCK = open();

    private static ServerSocket open() {
        try {
            return new ServerSocket(0);
        } catch (IOException e) {
            throw new IllegalStateException("cannot find a free port", e);
        }
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(() -> {
        CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
        plugin.setTargets(List.of(CloudEventTarget.builder("stuck")
                .url("http://localhost:" + STUCK.getLocalPort() + "/events")
                .defaultSource("/operaton/orders")
                .requestTimeout(Duration.ofSeconds(2))
                .maxAttempts(1)
                .build()));
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(10);
        plugin.setDeliveryFailureHandler((description, failure) -> {
            REJECTED.add(description);
            if (description.contains("multi-1")) {
                // an Error from the handler must not skip the report of the events after it
                throw new AssertionError("an Error from the handler");
            }
        });
        return plugin;
    });

    @AfterAll
    static void closeSocket() throws IOException {
        STUCK.close();
    }

    @Test
    void eventsAreReportedWhenAnEarlierCommittedListenerThrowsAndNothingStaysBuffered() {
        var executor = engine.getProcessEngineConfiguration().getCommandExecutorTxRequired();
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();

        try (LogCapture log = new LogCapture()) {
            assertThatThrownBy(() -> executor.execute(commandContext -> {
                        commandContext
                                .getTransactionContext()
                                .addTransactionListener(
                                        org.operaton.bpm.engine.impl.cfg.TransactionState.COMMITTED, ctx -> {
                                            throw new IllegalStateException("an earlier listener fails");
                                        });
                        runtime.startProcessInstanceByKey("emit-three");
                        return null;
                    }))
                    .hasMessageContaining("an earlier listener fails");

            assertThat(log.events())
                    .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR
                            && e.getFormattedMessage().contains("was NOT sent"))
                    .extracting(e -> e.getFormattedMessage())
                    .hasSize(3)
                    .satisfiesExactly(
                            m -> assertThat(m).contains("multi-1"),
                            m -> assertThat(m).contains("multi-2"),
                            m -> assertThat(m).contains("multi-3"));
        }

        assertThat(REJECTED).hasSize(3).allSatisfy(d -> assertThat(d).contains("multi-"));
        assertThat(AfterCommitBuffer.pending()).isZero();
    }
}
