/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import java.io.IOException;
import java.net.ServerSocket;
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

/**
 * The buffer is released whatever happens to the transaction: a rollback reports nothing, and a failure handler that
 * throws (even an {@link Error}) never makes the events after it skip their hand-over.
 */
@Deployment(resources = "bpmn/emit.bpmn")
class AfterCommitBufferLifecycleTest {

    private static final java.util.concurrent.atomic.AtomicInteger REJECTED_FILL =
            new java.util.concurrent.atomic.AtomicInteger();

    private static final List<String> HANDLED = new CopyOnWriteArrayList<>();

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
                .requestTimeout(Duration.ofSeconds(50))
                .maxAttempts(1)
                .build()));
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        plugin.setDeliveryFailureHandler((description, failure) -> {
            if (!description.contains("multi-")) {
                REJECTED_FILL.incrementAndGet();
                return;
            }
            HANDLED.add(description);
            if (description.contains("multi-1")) {
                throw new AssertionError("an Error from the handler");
            }
            if (description.contains("multi-2")) {
                throw new IllegalStateException("a failure from the handler");
            }
        });
        return plugin;
    });

    @AfterAll
    static void closeSocket() throws IOException {
        STUCK.close();
    }

    @Test
    void aRollbackReportsNothingAndReleasesTheBuffer() {
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();
        HANDLED.clear();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("emit-then-fail"))
                .isInstanceOf(RuntimeException.class);

        assertThat(HANDLED).isEmpty();
        assertThat(AfterCommitBuffer.pending()).isZero();
    }

    @Test
    void aFailureOrErrorOfTheHandlerNeverSkipsTheEventsAfterIt() {
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();
        boolean saturated = false;
        for (int i = 0; i < 5 && !saturated; i++) {
            long before = REJECTED_FILL.get();
            runtime.startProcessInstanceByKey("emit-delegate", Map.of("type", "com.acme.fill", "id", "fill-" + i));
            saturated = REJECTED_FILL.get() > before;
        }
        assertThat(saturated)
                .as("the sender thread and the queue place are taken")
                .isTrue();
        HANDLED.clear();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("emit-three"))
                .isInstanceOf(AssertionError.class)
                .hasMessage("an Error from the handler")
                .satisfies(
                        e -> assertThat(e.getSuppressed()).singleElement().isInstanceOf(IllegalStateException.class));

        assertThat(HANDLED).hasSize(3);
        assertThat(HANDLED.get(0)).contains("multi-1");
        assertThat(HANDLED.get(1)).contains("multi-2");
        assertThat(HANDLED.get(2)).contains("multi-3");
        assertThat(AfterCommitBuffer.pending()).isZero();
    }
}
