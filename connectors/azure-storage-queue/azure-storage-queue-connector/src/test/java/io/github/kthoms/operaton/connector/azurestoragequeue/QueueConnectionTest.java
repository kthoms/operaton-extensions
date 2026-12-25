/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.azure.storage.queue.QueueClient;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The operations of a connection against a real queue service (Azurite). */
class QueueConnectionTest {

    static QueueConnectionRegistry registry;
    static QueueConnection connection;

    @BeforeAll
    static void connect() {
        AzuriteSupport.ensureStarted();
        registry = new QueueConnectionRegistry(
                Map.of("azure", AzuriteSupport.config()), "azure", DeliveryFailureHandler.logging());
        connection = registry.connection("azure");
    }

    @AfterAll
    static void close() {
        registry.close();
    }

    @Test
    void sendReceiveDeleteRoundTrip() {
        String queue = AzuriteSupport.newQueue();
        connection.send(queue, "hello");

        List<ReceivedMessage> received = connection.receive(queue, 5, Duration.ofSeconds(30));
        assertThat(received).hasSize(1);
        ReceivedMessage message = received.get(0);
        assertThat(message.text()).isEqualTo("hello");
        assertThat(message.dequeueCount()).isEqualTo(1);
        assertThat(message.popReceipt()).isNotBlank();
        assertThat(message.toString()).doesNotContain("hello");
        // invisible while the visibility timeout runs
        assertThat(connection.receive(queue, 5, Duration.ofSeconds(30))).isEmpty();

        assertThat(connection.delete(queue, message.messageId(), message.popReceipt()))
                .isTrue();
        assertThat(connection.peek(queue, 5)).isEmpty();
    }

    @Test
    void peekChangesNothing() {
        String queue = AzuriteSupport.newQueue();
        connection.send(queue, "peeked");
        List<ReceivedMessage> first = connection.peek(queue, 1);
        List<ReceivedMessage> second = connection.peek(queue, 1);
        assertThat(first).hasSize(1);
        assertThat(first.get(0).popReceipt()).isNull();
        assertThat(second.get(0).messageId()).isEqualTo(first.get(0).messageId());
        assertThat(connection.receive(queue, 1, Duration.ofSeconds(30))).hasSize(1);
    }

    @Test
    void receiveReturnsAtMostTheRequestedNumber() {
        String queue = AzuriteSupport.newQueue();
        for (int i = 0; i < 5; i++) {
            connection.send(queue, "m" + i);
        }
        assertThat(connection.receive(queue, 3, Duration.ofSeconds(30))).hasSize(3);
        assertThat(connection.receive(queue, 32, Duration.ofSeconds(30))).hasSize(2);
        assertThat(connection.receive(queue, 32, Duration.ofSeconds(30))).isEmpty();
    }

    @Test
    void theCountIsBoundedByTheConnection() {
        String queue = AzuriteSupport.newQueue();
        assertThat(connection.receive(queue, 32, Duration.ofSeconds(1))).isEmpty();
        assertThatThrownBy(() -> connection.receive(queue, 33, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("between 1 and 32");
        assertThatThrownBy(() -> connection.peek(queue, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStalePopReceiptIsReportedAsGone() throws Exception {
        String queue = AzuriteSupport.newQueue();
        connection.send(queue, "x");
        ReceivedMessage first =
                connection.receive(queue, 1, Duration.ofSeconds(1)).get(0);
        // the visibility timeout ends and the message is received again with a new pop receipt
        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(300))
                .until(() -> {
                    List<ReceivedMessage> again = connection.receive(queue, 1, Duration.ofSeconds(30));
                    return !again.isEmpty() && again.get(0).dequeueCount() == 2;
                });
        assertThat(connection.delete(queue, first.messageId(), first.popReceipt()))
                .isFalse();
        assertThat(connection.setVisibility(queue, first.messageId(), first.popReceipt(), Duration.ZERO))
                .isFalse();
    }

    @Test
    void setVisibilityZeroMakesAMessageVisibleAtOnce() {
        String queue = AzuriteSupport.newQueue();
        connection.send(queue, "x");
        ReceivedMessage received =
                connection.receive(queue, 1, Duration.ofMinutes(5)).get(0);
        assertThat(connection.setVisibility(queue, received.messageId(), received.popReceipt(), Duration.ZERO))
                .isTrue();
        List<ReceivedMessage> again = connection.receive(queue, 1, Duration.ofSeconds(30));
        assertThat(again).hasSize(1);
        assertThat(again.get(0).text()).isEqualTo("x");
        assertThat(again.get(0).dequeueCount()).isEqualTo(2);
    }

    @Test
    void aMissingQueueFailsWithStatusAndCodeButWithoutTheServiceBody() {
        assertThatThrownBy(() -> connection.receive("no-such-queue-x", 1, Duration.ofSeconds(5)))
                .isInstanceOf(AzureStorageQueueException.class)
                .hasMessageContaining("connection 'azure'")
                .hasMessageContaining("receive failed: HTTP 404 QueueNotFound")
                .hasMessageNotContaining("RequestId")
                .hasMessageNotContaining(AzuriteSupport.ACCOUNT)
                .hasNoCause();
        assertThatThrownBy(() -> connection.requireReadable("no-such-queue-x", Duration.ofSeconds(5)))
                .hasMessageContaining("HTTP 404 QueueNotFound");
        connection.requireReadable(AzuriteSupport.newQueue(), Duration.ofSeconds(5));
    }

    @Test
    void invalidQueueNamesAreRefusedBeforeTheyReachAnUrl() {
        for (String name :
                new String[] {"ab", "UPPER-case", "a/b", "-lead", "dou--ble", "x".repeat(64), "a b c", "../x"}) {
            assertThatThrownBy(() -> connection.peek(name, 1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("queue name is not valid")
                    .hasMessageNotContaining(name);
        }
    }

    @Test
    void queuesAreCreatedOnlyWhenTheConnectionIsConfiguredTo() {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setCreateQueues(true);
        try (QueueConnectionRegistry creating =
                new QueueConnectionRegistry(Map.of("c", config), null, DeliveryFailureHandler.logging())) {
            String name = "created-" + System.nanoTime() % 100_000_000L;
            creating.connection("c").send(name, "made");
            QueueClient admin = AzuriteSupport.admin(name);
            assertThat(admin.receiveMessage().getMessageText()).isEqualTo("made");
        }
    }

    @Test
    void encodingBase64IsDoneByTheConnectorAndReadableByOtherClients() {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setMessageEncoding(QueueConnectionConfig.MessageEncoding.BASE64);
        try (QueueConnectionRegistry base64 =
                new QueueConnectionRegistry(Map.of("b", config), null, DeliveryFailureHandler.logging())) {
            String queue = AzuriteSupport.newQueue();
            io.github.kthoms.operaton.connector.azurestoragequeue.outbound.OutboundMessage message =
                    new io.github.kthoms.operaton.connector.azurestoragequeue.outbound.OutboundMessage(
                            queue, "{\"ä\":1}", null, null);
            base64.sender().sendNow(base64.connection("b"), message);
            String raw = AzuriteSupport.admin(queue).receiveMessage().getMessageText();
            assertThat(raw)
                    .isEqualTo(java.util.Base64.getEncoder()
                            .encodeToString("{\"ä\":1}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
    }

    @Test
    void aCallThatTheServerNeverAnswersFailsWithinTheCallTimeout() throws Exception {
        try (java.net.ServerSocket hanging = new java.net.ServerSocket(0)) {
            java.util.List<java.net.Socket> accepted = new java.util.concurrent.CopyOnWriteArrayList<>();
            Thread acceptor = new Thread(() -> {
                while (!hanging.isClosed()) {
                    try {
                        accepted.add(hanging.accept());
                    } catch (java.io.IOException e) {
                        return;
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            QueueConnectionConfig config = AzuriteSupport.config();
            config.setEndpoint("http://127.0.0.1:" + hanging.getLocalPort() + "/" + AzuriteSupport.ACCOUNT);
            config.setCallTimeout(Duration.ofSeconds(2));
            config.setConnectTimeout(Duration.ofSeconds(1));
            try (QueueConnectionRegistry stalled =
                    new QueueConnectionRegistry(Map.of("s", config), null, DeliveryFailureHandler.logging())) {
                long start = System.nanoTime();
                assertThatThrownBy(() -> stalled.connection("s").peek("some-queue", 1))
                        .isInstanceOf(AzureStorageQueueException.class)
                        .hasMessageContaining("peek failed");
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
            } finally {
                for (java.net.Socket socket : accepted) {
                    socket.close();
                }
            }
        }
    }

    @Test
    void theBodySizeCapPassesAtTheCapAndFailsOneByteAbove() {
        String queue = AzuriteSupport.newQueue();
        int cap = AzuriteSupport.config().getMaxBodyBytes();
        var sender = registry.sender();
        sender.sendNow(
                connection,
                new io.github.kthoms.operaton.connector.azurestoragequeue.outbound.OutboundMessage(
                        queue, "a".repeat(cap), null, null));
        assertThat(connection.peek(queue, 1).get(0).text()).hasSize(cap);

        assertThatThrownBy(() -> sender.sendNow(
                        connection,
                        new io.github.kthoms.operaton.connector.azurestoragequeue.outbound.OutboundMessage(
                                queue, "a".repeat(cap + 1), null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-body-bytes")
                .hasMessageNotContaining("aaaaaaaaaa");
        assertThat(connection.peek(queue, 32)).hasSize(1);
    }

    @Test
    void aConfiguredSmallerCapApplies() {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setMaxBodyBytes(10);
        try (QueueConnectionRegistry small =
                new QueueConnectionRegistry(Map.of("s", config), null, DeliveryFailureHandler.logging())) {
            String queue = AzuriteSupport.newQueue();
            var message = new io.github.kthoms.operaton.connector.azurestoragequeue.outbound.OutboundMessage(
                    queue, "1234567890", null, null);
            small.sender().sendNow(small.connection("s"), message);
            assertThatThrownBy(() -> small.sender()
                            .sendNow(
                                    small.connection("s"),
                                    new io.github.kthoms.operaton.connector.azurestoragequeue.outbound.OutboundMessage(
                                            queue, "12345678901", null, null)))
                    .hasMessageContaining("the limit of connection 's' is 10");
        }
    }

    @Test
    void aDeletedQueueIsAFailureNotAGoneMessage() {
        String queue = AzuriteSupport.newQueue();
        connection.send(queue, "x");
        ReceivedMessage received =
                connection.receive(queue, 1, Duration.ofSeconds(30)).get(0);
        AzuriteSupport.admin(queue).delete();
        assertThatThrownBy(() -> connection.delete(queue, received.messageId(), received.popReceipt()))
                .isInstanceOf(AzureStorageQueueException.class)
                .hasMessageContaining("HTTP 404 QueueNotFound");
        assertThatThrownBy(() ->
                        connection.setVisibility(queue, received.messageId(), received.popReceipt(), Duration.ZERO))
                .isInstanceOf(AzureStorageQueueException.class)
                .hasMessageContaining("HTTP 404 QueueNotFound");
    }

    @Test
    void aMessageThatIsGoneIsReportedAsGoneWhileTheQueueExists() {
        String queue = AzuriteSupport.newQueue();
        connection.send(queue, "x");
        ReceivedMessage received =
                connection.receive(queue, 1, Duration.ofSeconds(30)).get(0);
        assertThat(connection.delete(queue, received.messageId(), received.popReceipt()))
                .isTrue();
        // the message is deleted now: the queue is there, the message is not
        assertThat(connection.delete(queue, received.messageId(), received.popReceipt()))
                .isFalse();
    }

    @Test
    void aValueTheLibraryRefusesBecomesAnAzureStorageQueueExceptionWithoutTheLibrariesText() {
        String queue = AzuriteSupport.newQueue();
        connection.send(queue, "x");
        // 30 days: refused by the client or by the service, never passed on as the library's own text
        assertThatThrownBy(() -> connection.receive(queue, 1, Duration.ofDays(30)))
                .isInstanceOf(AzureStorageQueueException.class)
                .hasMessageContaining("receive failed:")
                .hasNoCause();
    }

    @Test
    void oneConnectionServesAtMostAFixedNumberOfQueueNames() {
        try (QueueConnectionRegistry capped = new QueueConnectionRegistry(
                Map.of("c", AzuriteSupport.config()), null, DeliveryFailureHandler.logging())) {
            QueueConnection capConnection = capped.connection("c");
            for (int i = 0; i < QueueConnection.MAX_QUEUES; i++) {
                capConnection.asyncClient("fixed-" + i);
            }
            // a name already served still works; one more is refused
            capConnection.asyncClient("fixed-0");
            assertThatThrownBy(() -> capConnection.asyncClient("one-too-many"))
                    .isInstanceOf(AzureStorageQueueException.class)
                    .hasMessageContaining("256 distinct queue names")
                    .hasMessageNotContaining("one-too-many");
        }
    }

    @Test
    void theQueueNameCapHoldsUnderConcurrentFirstUse() throws Exception {
        try (QueueConnectionRegistry capped = new QueueConnectionRegistry(
                Map.of("c", AzuriteSupport.config()), null, DeliveryFailureHandler.logging())) {
            QueueConnection capConnection = capped.connection("c");
            int threads = 8;
            int names = QueueConnection.MAX_QUEUES + 64;
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
            java.util.concurrent.atomic.AtomicInteger served = new java.util.concurrent.atomic.AtomicInteger();
            java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < names; i++) {
                        try {
                            capConnection.asyncClient("race-" + i);
                            served.incrementAndGet();
                        } catch (AzureStorageQueueException expected) {
                            // over the cap
                        }
                    }
                }));
            }
            for (java.util.concurrent.Future<?> f : futures) {
                f.get();
            }
            pool.shutdown();
            // every name is distinct per index, so exactly MAX_QUEUES names are served, however many threads asked
            java.util.Set<String> ok = new java.util.HashSet<>();
            for (int i = 0; i < names; i++) {
                try {
                    capConnection.asyncClient("race-" + i);
                    ok.add("race-" + i);
                } catch (AzureStorageQueueException expected) {
                    // over the cap
                }
            }
            assertThat(ok).hasSize(QueueConnection.MAX_QUEUES);
        }
    }
}
