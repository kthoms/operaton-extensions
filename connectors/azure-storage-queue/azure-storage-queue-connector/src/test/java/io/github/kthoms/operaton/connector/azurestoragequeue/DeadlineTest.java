/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azurestoragequeue.action.DeleteAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.ReceiveAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A service that accepts connections and never answers: one connector action, however many calls it makes (creating the
 * queue, receiving, releasing), is over after about one call-timeout, and the startup check after the startup timeout.
 */
class DeadlineTest {

    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(2);

    private ServerSocket hanging;
    private final List<Socket> accepted = new CopyOnWriteArrayList<>();

    @BeforeEach
    void listen() throws IOException {
        hanging = new ServerSocket(0);
        Thread acceptor = new Thread(() -> {
            while (!hanging.isClosed()) {
                try {
                    accepted.add(hanging.accept());
                } catch (IOException e) {
                    return;
                }
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
    }

    @AfterEach
    void stop() throws IOException {
        hanging.close();
        for (Socket socket : accepted) {
            socket.close();
        }
    }

    private QueueConnectionRegistry stalled(boolean createQueues, Duration callTimeout) {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setEndpoint("http://127.0.0.1:" + hanging.getLocalPort() + "/" + AzuriteSupport.ACCOUNT);
        config.setCallTimeout(callTimeout);
        config.setConnectTimeout(Duration.ofSeconds(1));
        config.setCreateQueues(createQueues);
        return new QueueConnectionRegistry(Map.of("s", config), null, DeliveryFailureHandler.logging());
    }

    private static Duration since(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    @Test
    void aReceiveThatCreatesTheQueueFirstFailsWithinOneCallTimeout() {
        try (QueueConnectionRegistry registry = stalled(true, CALL_TIMEOUT)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> ReceiveAction.execute(registry, Map.of("queue", "some-queue"), false, true))
                    .isInstanceOf(AzureStorageQueueException.class);
            // create + receive on separate full timeouts would take 4 seconds and more
            assertThat(since(start)).isLessThan(Duration.ofMillis(3500));
        }
    }

    @Test
    void aDeleteThatCreatesTheQueueFirstFailsWithinOneCallTimeout() {
        try (QueueConnectionRegistry registry = stalled(true, CALL_TIMEOUT)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> DeleteAction.execute(
                            registry, Map.of("queue", "some-queue", "messageId", "m", "popReceipt", "p"), true))
                    .isInstanceOf(AzureStorageQueueException.class);
            assertThat(since(start)).isLessThan(Duration.ofMillis(3500));
        }
    }

    @Test
    void releasingSeveralMessagesSharesTheDeadlineOfTheAction() {
        try (QueueConnectionRegistry registry = stalled(false, CALL_TIMEOUT)) {
            QueueConnection connection = registry.connection("s");
            List<ReceivedMessage> messages = List.of(
                    new ReceivedMessage("m1", "p1", "x", 1, null, null, null),
                    new ReceivedMessage("m2", "p2", "x", 1, null, null, null),
                    new ReceivedMessage("m3", "p3", "x", 1, null, null, null),
                    new ReceivedMessage("m4", "p4", "x", 1, null, null, null));
            long start = System.nanoTime();
            // each release on its own call-timeout would hold the caller for 8 seconds
            ReceiveAction.release(connection, "some-queue", messages, connection.deadline());
            assertThat(since(start)).isLessThan(Duration.ofMillis(3500));
        }
    }

    @Test
    void theStartupCheckThatCreatesTheQueueFailsWithinTheStartupTimeout() {
        // the call-timeout is long: only the startup timeout bounds the check
        try (QueueConnectionRegistry registry = stalled(true, Duration.ofSeconds(30))) {
            QueueConnection connection = registry.connection("s");
            long start = System.nanoTime();
            assertThatThrownBy(() -> connection.requireReadable("some-queue", Duration.ofSeconds(2)))
                    .isInstanceOf(AzureStorageQueueException.class)
                    .hasMessageContaining("failed");
            assertThat(since(start)).isLessThan(Duration.ofMillis(4500));
        }
    }
}
