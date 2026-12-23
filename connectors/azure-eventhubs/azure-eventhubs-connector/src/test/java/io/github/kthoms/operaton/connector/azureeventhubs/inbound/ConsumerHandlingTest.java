/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * What a consumer does with a round of events on a real embedded engine, without Azure: the engine call, the checkpoint
 * after it, the retry in place, skipping, stopping and the drop of duplicates (rounds 1 to 3).
 */
class ConsumerHandlingTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static InboundSubscription.Builder start() {
        return InboundSubscription.builder("s")
                .eventHub("hub")
                .startProcess("start-route")
                .businessKey("$.orderId")
                .variable("payload", "body")
                .variable("amount", "$.amount")
                .retryBackoff(Duration.ofMillis(20))
                .maxRetryBackoff(Duration.ofMillis(40));
    }

    private static InboundSubscription.Builder correlate() {
        return InboundSubscription.builder("c")
                .eventHub("hub")
                .correlateMessage("alert")
                .correlationKey("orderId", "$.orderId")
                .retryBackoff(Duration.ofMillis(20))
                .maxRetryBackoff(Duration.ofMillis(40));
    }

    private static EventHubsProcessConsumer consumer(InboundSubscription subscription) {
        MessageHandler handler =
                new MessageHandler(subscription, engine.getRuntimeService(), engine.getHistoryService());
        return EventHubsProcessConsumer.create(subscription, null, handler, Duration.ofSeconds(5));
    }

    private static InboundMessage event(long sequence, String body) {
        return new InboundMessage(
                "hub",
                "$Default",
                "0",
                sequence,
                String.valueOf(sequence * 10),
                body,
                body.length(),
                Map.of(),
                null,
                null,
                null,
                null,
                Instant.now());
    }

    private static InboundMessage event(long sequence, String body, long bodyBytes) {
        return new InboundMessage(
                "hub",
                "$Default",
                "0",
                sequence,
                String.valueOf(sequence * 10),
                body,
                bodyBytes,
                Map.of(),
                null,
                null,
                null,
                null,
                Instant.now());
    }

    private long instances(String key) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(key)
                .count();
    }

    // ------------------------------------------------------------------------------------------ round 1: happy path

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aStartRouteStartsAnInstanceWithBusinessKeyVariablesAndTheEventIdThenCheckpoints() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        AtomicInteger checkpoints = new AtomicInteger();

        consumer.handleBatch(List.of(event(5, "{\"orderId\":\"o-1\",\"amount\":12.5}")), () -> {
            // the engine command committed before the checkpoint is taken
            assertThat(instances("start-route")).isEqualTo(1);
            checkpoints.incrementAndGet();
        });

        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("start-route")
                .singleResult();
        assertThat(instance.getBusinessKey()).isEqualTo("o-1");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "amount"))
                .isEqualTo(12.5);
        assertThat(engine.getRuntimeService()
                        .getVariable(instance.getId(), "payload")
                        .toString())
                .contains("\"o-1\"");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), InboundSubscription.EVENT_ID_VARIABLE))
                .isEqualTo("(default)/s/hub/$Default/0/5");
        assertThat(checkpoints).hasValue(1);
        assertThat(consumer.handledCount()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void theRoundIsCheckpointedOnceAfterTheLastEvent() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        AtomicInteger checkpoints = new AtomicInteger();

        consumer.handleBatch(
                List.of(
                        event(1, "{\"orderId\":\"a\",\"amount\":1}"),
                        event(2, "{\"orderId\":\"b\",\"amount\":2}"),
                        event(3, "{\"orderId\":\"c\",\"amount\":3}")),
                () -> {
                    assertThat(instances("start-route")).isEqualTo(3);
                    checkpoints.incrementAndGet();
                });

        assertThat(checkpoints).hasValue(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void aCorrelateRouteReachesTheWaitingInstanceAndSetsVariables() {
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", Variables.putValue("orderId", "o-7"));
        engine.getRuntimeService().startProcessInstanceByKey("wait-message", Variables.putValue("orderId", "o-8"));
        InboundSubscription subscription =
                correlate().variable("detail", "$.detail").build();

        consumer(subscription).handleBatch(List.of(event(1, "{\"orderId\":\"o-7\",\"detail\":\"hot\"}")), () -> {});

        Task task = engine.getTaskService().createTaskQuery().singleResult();
        assertThat(task.getProcessInstanceId()).isEqualTo(waiting.getId());
        assertThat(engine.getRuntimeService().getVariable(waiting.getId(), "detail"))
                .isEqualTo("hot");
    }

    @Test
    @Deployment(resources = "bpmn/message-start.bpmn")
    void aStartByMessageRouteStartsThroughTheMessageStartEvent() {
        InboundSubscription subscription = InboundSubscription.builder("m")
                .eventHub("hub")
                .startByMessage("start-by-event")
                .businessKey("$.id")
                .build();

        consumer(subscription).handleBatch(List.of(event(1, "{\"id\":\"k-1\"}")), () -> {});

        assertThat(instances("message-start")).isEqualTo(1);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("k-1")
                        .count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void aCorrelateRouteNeverStartsAProcessEvenWhenAMessageStartEventHasTheName() {
        // "alert" is the name of an intermediate event only; a waiting instance is required
        InboundSubscription subscription =
                correlate().onFailure(FailureHandling.SKIP).maxAttempts(1).build();
        EventHubsProcessConsumer consumer = consumer(subscription);

        consumer.handleBatch(List.of(event(1, "{\"orderId\":\"nobody\"}")), () -> {});

        assertThat(consumer.skippedCount()).isEqualTo(1);
        assertThat(instances("wait-message")).isZero();
    }

    @Test
    void theEngineIsChecked() {
        InboundSubscription subscription = correlate().build();
        // fails loudly at consumer start when the engine's correlation builder cannot be restricted to waiting
        // executions
        new MessageHandler(subscription, engine.getRuntimeService(), engine.getHistoryService()).verifyEngine();
    }

    // ------------------------------------------------------------------------------------------ duplicates

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aStartRouteDropsAnEventItAlreadyStartedAnInstanceFor() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        InboundMessage same = event(9, "{\"orderId\":\"d-1\",\"amount\":1}");
        AtomicInteger checkpoints = new AtomicInteger();

        consumer.handleBatch(List.of(same), checkpoints::incrementAndGet);
        consumer.handleBatch(List.of(same), checkpoints::incrementAndGet);

        assertThat(instances("start-route")).isEqualTo(1);
        // the duplicate is handled (dropped) and its round checkpointed
        assertThat(checkpoints).hasValue(2);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aDuplicateIsAlsoDroppedWhenTheFirstInstanceIsFinished() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        InboundMessage same = event(10, "{\"orderId\":\"d-2\",\"amount\":1}");
        consumer.handleBatch(List.of(same), () -> {});
        Task task = engine.getTaskService().createTaskQuery().singleResult();
        engine.getTaskService().complete(task.getId());
        assertThat(instances("start-route")).isZero();

        consumer.handleBatch(List.of(same), () -> {});

        assertThat(instances("start-route")).isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("start-route")
                        .count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anEventWithAnotherSequenceNumberIsNotADuplicate() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        consumer.handleBatch(List.of(event(20, "{\"orderId\":\"x\",\"amount\":1}")), () -> {});
        consumer.handleBatch(List.of(event(21, "{\"orderId\":\"x\",\"amount\":1}")), () -> {});

        assertThat(instances("start-route")).isEqualTo(2);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void subscriptionsOnOneHubAndGroupWithOtherContainersOrConnectionsEachStartTheirOwnInstance() {
        EventHubsProcessConsumer first =
                consumer(start().checkpointContainer("c1").build());
        EventHubsProcessConsumer second = consumer(InboundSubscription.builder("s2")
                .eventHub("hub")
                .checkpointContainer("c2")
                .startProcess("start-route")
                .businessKey("$.orderId")
                .variable("payload", "body")
                .variable("amount", "$.amount")
                .build());
        EventHubsProcessConsumer otherNamespace =
                consumer(start().connection("other").build());
        InboundMessage same = event(40, "{\"orderId\":\"x\",\"amount\":1}");

        first.handleBatch(List.of(same), () -> {});
        second.handleBatch(List.of(same), () -> {});
        otherNamespace.handleBatch(List.of(same), () -> {});
        assertThat(instances("start-route")).isEqualTo(3);

        // the same subscription redelivering is still dropped
        first.handleBatch(List.of(same), () -> {});
        second.handleBatch(List.of(same), () -> {});
        otherNamespace.handleBatch(List.of(same), () -> {});
        assertThat(instances("start-route")).isEqualTo(3);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aRoundThatFinishesAfterTheShutdownTimeoutDoesNotCheckpoint() throws Exception {
        java.util.concurrent.CountDownLatch inHandler = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        InboundSubscription subscription = start().build();
        MessageHandler slow = new MessageHandler(subscription, engine.getRuntimeService(), engine.getHistoryService()) {
            @Override
            void handle(InboundMessage message) {
                inHandler.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                super.handle(message);
            }
        };
        EventHubsProcessConsumer consumer =
                EventHubsProcessConsumer.create(subscription, null, slow, Duration.ofMillis(100));
        AtomicInteger checkpoints = new AtomicInteger();
        CompletableFuture<Void> round = CompletableFuture.runAsync(() -> consumer.handleBatch(
                List.of(event(50, "{\"orderId\":\"late\",\"amount\":1}")), checkpoints::incrementAndGet));
        assertThat(inHandler.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        consumer.close();
        release.countDown();
        round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS).join();

        assertThat(checkpoints).hasValue(0);
        assertThat(instances("start-route")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void withDeduplicationOffADuplicateStartsAnotherInstance() {
        EventHubsProcessConsumer consumer = consumer(start().deduplicate(false).build());
        InboundMessage same = event(30, "{\"orderId\":\"x\",\"amount\":1}");
        consumer.handleBatch(List.of(same), () -> {});
        consumer.handleBatch(List.of(same), () -> {});

        assertThat(instances("start-route")).isEqualTo(2);
    }

    // ------------------------------------------------------------------------------------------ round 2: bad input

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anEventThatDoesNotFitTheMappingIsSkippedAtOnceUnderSkipWithoutThePayloadInTheLog() {
        EventHubsProcessConsumer consumer =
                consumer(start().onFailure(FailureHandling.SKIP).build());
        AtomicInteger checkpoints = new AtomicInteger();

        consumer.handleBatch(
                List.of(event(1, "this is not json PAYLOAD-SECRET"), event(2, "{\"orderId\":\"ok\",\"amount\":1}")),
                checkpoints::incrementAndGet);

        assertThat(consumer.skippedCount()).isEqualTo(1);
        assertThat(consumer.errorCount()).isEqualTo(1);
        assertThat(consumer.lastError()).isInstanceOf(MappingException.class).hasMessageNotContaining("PAYLOAD-SECRET");
        assertThat(instances("start-route")).isEqualTo(1);
        assertThat(checkpoints).hasValue(1);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anEventWithoutItsBusinessKeyIsPoison() {
        EventHubsProcessConsumer consumer =
                consumer(start().onFailure(FailureHandling.SKIP).build());

        consumer.handleBatch(List.of(event(1, "{\"amount\":1}")), () -> {});

        assertThat(consumer.lastError()).isInstanceOf(MappingException.class).hasMessageContaining("yields no value");
        assertThat(instances("start-route")).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aBusinessKeyOverTheColumnWidthIsPoison() {
        EventHubsProcessConsumer consumer =
                consumer(start().onFailure(FailureHandling.SKIP).build());
        String key = "k".repeat(InboundSubscription.MAX_BUSINESS_KEY_LENGTH + 1);

        consumer.handleBatch(List.of(event(1, "{\"orderId\":\"" + key + "\",\"amount\":1}")), () -> {});

        assertThat(consumer.lastError()).isInstanceOf(MappingException.class).hasMessageContaining("business key");
        assertThat(instances("start-route")).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anEventOneByteOverTheBodyLimitIsPoisonAndTheOneAtTheLimitIsNot() {
        InboundSubscription subscription =
                start().maxBodyBytes(100).onFailure(FailureHandling.SKIP).build();
        EventHubsProcessConsumer consumer = consumer(subscription);
        String atLimit = "{\"orderId\":\"a\",\"amount\":1}";

        consumer.handleBatch(List.of(event(1, atLimit, 100)), () -> {});
        consumer.handleBatch(List.of(event(2, "", 101)), () -> {});

        assertThat(consumer.handledCount()).isEqualTo(1);
        assertThat(consumer.skippedCount()).isEqualTo(1);
        assertThat(instances("start-route")).isEqualTo(1);
        assertThat(consumer.lastError()).isInstanceOf(MappingException.class).hasMessageContaining("max-body-bytes");
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aTextOverTheStringVariableLimitWithoutAJsonSerializerIsPoison() {
        EventHubsProcessConsumer consumer =
                consumer(start().onFailure(FailureHandling.SKIP).build());
        String body = "{\"orderId\":\"o\",\"amount\":1,\"pad\":\"" + "x".repeat(2100) + "\"}";

        consumer.handleBatch(List.of(event(1, body)), () -> {});

        assertThat(consumer.lastError()).isInstanceOf(MappingException.class).hasMessageContaining("cannot be stored");
        assertThat(instances("start-route")).isZero();
    }

    // ------------------------------------------------------------------------------------------ round 3: failure

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void blockRetriesTheSameEventInPlaceUntilTheInstanceWaitsThenCheckpoints() {
        EventHubsProcessConsumer consumer = consumer(correlate().build());
        AtomicInteger checkpoints = new AtomicInteger();
        CompletableFuture<Void> round = CompletableFuture.runAsync(() -> consumer.handleBatch(
                List.of(event(1, "{\"orderId\":\"late\"}"), event(2, "{\"orderId\":\"late\"}")),
                checkpoints::incrementAndGet));

        await().atMost(Duration.ofSeconds(20)).until(() -> consumer.errorCount() >= 2);
        // nothing is lost and nothing is checkpointed while the event fails
        assertThat(checkpoints).hasValue(0);
        assertThat(round).isNotDone();
        engine.getRuntimeService().startProcessInstanceByKey("wait-message", Variables.putValue("orderId", "late"));
        // the first event correlates; the second one finds no waiting instance any more and blocks the round
        await().atMost(Duration.ofSeconds(20)).until(() -> consumer.handledCount() == 1);
        engine.getRuntimeService().startProcessInstanceByKey("wait-message", Variables.putValue("orderId", "late"));
        round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS).join();

        assertThat(consumer.handledCount()).isEqualTo(2);
        assertThat(consumer.skippedCount()).isZero();
        assertThat(checkpoints).hasValue(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void skipGivesUpAfterTheMaxAttemptsLogsAndCheckpoints() {
        EventHubsProcessConsumer consumer = consumer(
                correlate().onFailure(FailureHandling.SKIP).maxAttempts(3).build());
        AtomicInteger checkpoints = new AtomicInteger();

        consumer.handleBatch(List.of(event(1, "{\"orderId\":\"never\"}")), checkpoints::incrementAndGet);

        assertThat(consumer.errorCount()).isEqualTo(3);
        assertThat(consumer.skippedCount()).isEqualTo(1);
        assertThat(consumer.handledCount()).isZero();
        assertThat(checkpoints).hasValue(1);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void stoppingWhileAnEventBlocksAbandonsTheRoundWithoutCheckpointAndKeepsWhatCommitted() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        AtomicInteger checkpoints = new AtomicInteger();
        CompletableFuture<Void> round = CompletableFuture.runAsync(() -> consumer.handleBatch(
                List.of(event(1, "{\"orderId\":\"good\",\"amount\":1}"), event(2, "not json")),
                checkpoints::incrementAndGet));

        await().atMost(Duration.ofSeconds(20)).until(() -> consumer.errorCount() >= 2);
        consumer.close();

        assertThatThrownBy(() -> round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                        .join())
                .hasCauseInstanceOf(EventHubsProcessConsumer.StoppingException.class);
        assertThat(checkpoints).hasValue(0);
        // the first event committed in the engine before the stop: it is delivered again after the restart, where the
        // deduplication drops it
        assertThat(instances("start-route")).isEqualTo(1);
    }

    @Test
    void aClosedConsumerRefusesNewRounds() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        consumer.close();

        assertThatThrownBy(() -> consumer.handleBatch(List.of(event(1, "{}")), () -> {}))
                .isInstanceOf(EventHubsProcessConsumer.StoppingException.class);
        consumer.close();
    }

    @Test
    void aConsumerWithoutAConnectionRefusesToStart() {
        assertThatThrownBy(() -> consumer(start().build()).start())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no connection");
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aFailureInTheCheckpointReachesTheCallerAndTheEventIsDeliveredAgainWithoutADuplicateInstance() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        InboundMessage message = event(40, "{\"orderId\":\"cp\",\"amount\":1}");

        assertThatThrownBy(() -> consumer.handleBatch(List.of(message), () -> {
                    throw new IllegalStateException("blob store down");
                }))
                .hasMessageContaining("blob store down");
        // redelivery after the failed checkpoint
        AtomicInteger checkpoints = new AtomicInteger();
        consumer.handleBatch(List.of(message), checkpoints::incrementAndGet);

        assertThat(instances("start-route")).isEqualTo(1);
        assertThat(checkpoints).hasValue(1);
    }
    // ------------------------------------------------------------------------- conversion failures and closing

    /** An event as the Azure client delivers it, with an application property the JSON writer cannot write. */
    private static com.azure.messaging.eventhubs.EventData unconvertible(String body) {
        com.azure.messaging.eventhubs.EventData event = received(body, 60);
        event.getProperties().put("bad", new Object());
        return event;
    }

    /**
     * An event as the client delivers it: with the sequence number the service sets on every received event (an
     * {@code EventData} built by hand has none, and the system properties that carry it cannot be set from outside the
     * SDK's package).
     */
    static com.azure.messaging.eventhubs.EventData received(String body, long sequenceNumber) {
        return new com.azure.messaging.eventhubs.EventData(body) {
            @Override
            public Long getSequenceNumber() {
                return sequenceNumber;
            }
        };
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anEventWhosePropertiesCannotBeConvertedIsPoisonAndSkipSkipsItAndHandlesTheRestOfTheRound() {
        EventHubsProcessConsumer consumer =
                consumer(start().onFailure(FailureHandling.SKIP).build());
        AtomicInteger checkpoints = new AtomicInteger();
        com.azure.messaging.eventhubs.EventData good = received("{\"orderId\":\"conv-ok\",\"amount\":1}", 61);
        good.getProperties().put("fine", 42);

        consumer.handleEvents(
                "0",
                List.of(unconvertible("{\"orderId\":\"conv-bad\",\"amount\":1}"), good),
                checkpoints::incrementAndGet);

        assertThat(consumer.skippedCount()).isEqualTo(1);
        assertThat(consumer.handledCount()).isEqualTo(1);
        assertThat(checkpoints).hasValue(1);
        assertThat(consumer.lastError())
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("cannot be converted")
                .hasMessageContaining("hub/0/");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("conv-ok")
                        .count())
                .isEqualTo(1);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("conv-bad")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anEventWhosePropertiesCannotBeConvertedBlocksThePartitionUnderBlockWithoutACheckpoint() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        AtomicInteger checkpoints = new AtomicInteger();
        CompletableFuture<Void> round = CompletableFuture.runAsync(() -> consumer.handleEvents(
                "0",
                List.of(unconvertible("{\"orderId\":\"conv-block\",\"amount\":1}")),
                checkpoints::incrementAndGet));

        await().atMost(Duration.ofSeconds(20)).until(() -> consumer.errorCount() >= 2);
        assertThat(round).isNotDone();
        assertThat(consumer.lastError()).isInstanceOf(MappingException.class);
        consumer.close();

        assertThatThrownBy(() -> round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                        .join())
                .hasCauseInstanceOf(EventHubsProcessConsumer.StoppingException.class);
        assertThat(checkpoints).hasValue(0);
        assertThat(consumer.skippedCount()).isZero();
    }

    private static com.azure.messaging.eventhubs.EventData receivedBytes(byte[] body, long sequenceNumber) {
        return new com.azure.messaging.eventhubs.EventData(body) {
            @Override
            public Long getSequenceNumber() {
                return sequenceNumber;
            }
        };
    }

    /** 'A', a lone 0xC3 (a two-byte lead without its continuation), '(' and 'B': not UTF-8. */
    private static final byte[] NOT_UTF8 = {'A', (byte) 0xC3, '(', 'B'};

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aBodyThatIsNotUtf8IsSkippedAtOnceUnderSkipAndTheNextEventIsHandled() {
        EventHubsProcessConsumer consumer =
                consumer(start().onFailure(FailureHandling.SKIP).build());
        AtomicInteger checkpoints = new AtomicInteger();

        consumer.handleEvents(
                "0",
                List.of(receivedBytes(NOT_UTF8, 70), received("{\"orderId\":\"utf-ok\",\"amount\":1}", 71)),
                checkpoints::incrementAndGet);

        assertThat(consumer.skippedCount()).isEqualTo(1);
        assertThat(consumer.errorCount()).isEqualTo(1);
        assertThat(consumer.handledCount()).isEqualTo(1);
        assertThat(checkpoints).hasValue(1);
        assertThat(instances("start-route")).isEqualTo(1);
        assertThat(consumer.lastError())
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("not UTF-8 text")
                .hasMessageContaining("invalid at byte 1")
                .hasMessageContaining("partition 0");
        assertThat(consumer.lastError().getMessage()).doesNotContain("A(B");
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aBodyThatIsNotUtf8BlocksThePartitionUnderBlockWithoutACheckpoint() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        AtomicInteger checkpoints = new AtomicInteger();
        CompletableFuture<Void> round = CompletableFuture.runAsync(() -> consumer.handleEvents(
                "0",
                List.of(receivedBytes(NOT_UTF8, 72), received("{\"orderId\":\"behind\",\"amount\":1}", 73)),
                checkpoints::incrementAndGet));

        await().atMost(Duration.ofSeconds(20)).until(() -> consumer.errorCount() >= 2);
        assertThat(round).isNotDone();
        assertThat(consumer.lastError()).isInstanceOf(MappingException.class).hasMessageContaining("not UTF-8 text");
        consumer.close();

        assertThatThrownBy(() -> round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                        .join())
                .hasCauseInstanceOf(EventHubsProcessConsumer.StoppingException.class);
        assertThat(checkpoints).hasValue(0);
        assertThat(consumer.skippedCount()).isZero();
        assertThat(consumer.handledCount()).isZero();
        assertThat(instances("start-route")).isZero();
    }

    @Test
    void anEmptyRoundIsNotCheckpointed() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        AtomicInteger checkpoints = new AtomicInteger();

        consumer.handleEvents("0", List.of(), checkpoints::incrementAndGet);

        assertThat(checkpoints).hasValue(0);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void closeWaitsForTheRoundInProgressAtMostTheShutdownTimeout() throws Exception {
        MessageHandler handler =
                new MessageHandler(start().build(), engine.getRuntimeService(), engine.getHistoryService());
        EventHubsProcessConsumer consumer =
                EventHubsProcessConsumer.create(start().build(), null, handler, Duration.ofMillis(500));
        java.util.concurrent.CountDownLatch inCheckpoint = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        CompletableFuture<Void> round = CompletableFuture.runAsync(() ->
                consumer.handleBatch(List.of(event(70, "{\"orderId\":\"slow\",\"amount\":1}")), () -> {
                    inCheckpoint.countDown();
                    try {
                        release.await(30, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
        assertThat(inCheckpoint.await(20, java.util.concurrent.TimeUnit.SECONDS))
                .isTrue();

        long begin = System.nanoTime();
        consumer.close();
        Duration closing = Duration.ofNanos(System.nanoTime() - begin);

        // it waited for the round, and gave up after the shutdown timeout
        assertThat(closing).isGreaterThanOrEqualTo(Duration.ofMillis(450)).isLessThan(Duration.ofSeconds(5));
        assertThat(round).isNotDone();
        release.countDown();
        round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS).join();
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void closeCalledFromTheConsumersOwnHandlerDoesNotWaitForItself() {
        EventHubsProcessConsumer consumer = consumer(start().build()); // shutdown timeout 5 s
        AtomicInteger checkpoints = new AtomicInteger();
        long[] closing = new long[1];

        consumer.handleBatch(List.of(event(80, "{\"orderId\":\"self\",\"amount\":1}")), () -> {
            long begin = System.nanoTime();
            consumer.close();
            closing[0] = System.nanoTime() - begin;
            checkpoints.incrementAndGet();
        });

        assertThat(Duration.ofNanos(closing[0])).isLessThan(Duration.ofSeconds(2));
        assertThat(checkpoints).hasValue(1);
        assertThat(consumer.isRunning()).isFalse();
        assertThatThrownBy(() -> consumer.handleBatch(List.of(event(81, "{}")), () -> {}))
                .isInstanceOf(EventHubsProcessConsumer.StoppingException.class);
    }

    // ------------------------------------------------------------------------------------------ review round 1

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anEventWithoutSequenceNumberFailsTheRoundWithContextInsteadOfAMadeUpNumber() {
        EventHubsProcessConsumer consumer = consumer(start().build()); // deduplicate on (the default)
        AtomicInteger checkpoints = new AtomicInteger();

        assertThatThrownBy(() -> consumer.handleEvents(
                        "3",
                        List.of(new com.azure.messaging.eventhubs.EventData("{\"orderId\":\"no-seq\",\"amount\":1}")),
                        checkpoints::incrementAndGet))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("event without sequence number in partition 3 of subscription 's'");

        assertThat(instances("start-route")).isZero();
        assertThat(checkpoints).hasValue(0);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void afterCloseGaveUpTheRestOfTheRoundDoesNotReachTheEngine() throws Exception {
        java.util.concurrent.CountDownLatch inHandler = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        InboundSubscription subscription = start().build();
        MessageHandler slowFirst =
                new MessageHandler(subscription, engine.getRuntimeService(), engine.getHistoryService()) {
                    @Override
                    void handle(InboundMessage message) {
                        if (calls.incrementAndGet() == 1) {
                            inHandler.countDown();
                            try {
                                release.await(30, java.util.concurrent.TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        super.handle(message);
                    }
                };
        EventHubsProcessConsumer consumer =
                EventHubsProcessConsumer.create(subscription, null, slowFirst, Duration.ofMillis(100));
        AtomicInteger checkpoints = new AtomicInteger();
        CompletableFuture<Void> round = CompletableFuture.runAsync(() -> consumer.handleBatch(
                List.of(
                        event(90, "{\"orderId\":\"in-progress\",\"amount\":1}"),
                        event(91, "{\"orderId\":\"behind\",\"amount\":1}"),
                        event(92, "{\"orderId\":\"behind-2\",\"amount\":1}")),
                checkpoints::incrementAndGet));
        assertThat(inHandler.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        consumer.close(); // gives up after 100 ms
        release.countDown();

        assertThatThrownBy(() -> round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                        .join())
                .hasCauseInstanceOf(EventHubsProcessConsumer.StoppingException.class);
        // the event in progress committed; the two behind it were never handed to the engine
        assertThat(calls).hasValue(1);
        assertThat(instances("start-route")).isEqualTo(1);
        assertThat(checkpoints).hasValue(0);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anInterruptedCloseAbandonsTheRoundLikeATimeout() throws Exception {
        java.util.concurrent.CountDownLatch inHandler = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        InboundSubscription subscription = start().build();
        MessageHandler slow = new MessageHandler(subscription, engine.getRuntimeService(), engine.getHistoryService()) {
            @Override
            void handle(InboundMessage message) {
                inHandler.countDown();
                try {
                    release.await(30, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                super.handle(message);
            }
        };
        EventHubsProcessConsumer consumer =
                EventHubsProcessConsumer.create(subscription, null, slow, Duration.ofSeconds(30));
        AtomicInteger checkpoints = new AtomicInteger();
        CompletableFuture<Void> round = CompletableFuture.runAsync(() -> consumer.handleBatch(
                List.of(event(95, "{\"orderId\":\"interrupted\",\"amount\":1}")), checkpoints::incrementAndGet));
        assertThat(inHandler.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        Thread closer = new Thread(consumer::close, "closer");
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> closer.getState() == Thread.State.TIMED_WAITING);
        closer.interrupt();
        closer.join(10_000);
        assertThat(closer.isAlive()).isFalse();
        release.countDown();
        round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS).join();

        // close() returned without the round: a late checkpoint could overwrite the next owner's
        assertThat(checkpoints).hasValue(0);
        assertThat(instances("start-route")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aRetryWhoseOwnershipCheckReportsALossStopsTheRoundWithoutCheckpoint() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        AtomicInteger checkpoints = new AtomicInteger();
        AtomicInteger checks = new AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean lost = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable requireOwned = () -> {
            checks.incrementAndGet();
            if (lost.get()) {
                throw new EventHubsProcessConsumer.PartitionLostException("lost in test");
            }
        };
        CompletableFuture<Void> round = CompletableFuture.runAsync(() ->
                consumer.handleBatch(List.of(event(100, "not json")), requireOwned, checkpoints::incrementAndGet));
        // the ownership is checked before every retry
        await().atMost(Duration.ofSeconds(20)).until(() -> consumer.errorCount() >= 3 && checks.get() >= 2);
        assertThat(round).isNotDone();

        lost.set(true);

        assertThatThrownBy(() -> round.orTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                        .join())
                .hasCauseInstanceOf(EventHubsProcessConsumer.PartitionLostException.class);
        assertThat(checkpoints).hasValue(0);
        assertThat(consumer.skippedCount()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void theOwnershipIsCheckedBeforeTheCheckpointAndALossSkipsIt() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        AtomicInteger checkpoints = new AtomicInteger();

        assertThatThrownBy(() -> consumer.handleBatch(
                        List.of(event(130, "{\"orderId\":\"own-1\",\"amount\":1}")),
                        () -> {
                            throw new EventHubsProcessConsumer.PartitionLostException("lost in test");
                        },
                        checkpoints::incrementAndGet))
                .isInstanceOf(EventHubsProcessConsumer.PartitionLostException.class);
        // the engine call committed; the new owner's redelivery is dropped as a duplicate
        assertThat(instances("start-route")).isEqualTo(1);
        assertThat(checkpoints).hasValue(0);
    }

    @Test
    void anOwnershipRecordMakesThisProcessorTheOwnerOnlyWhenItNamesItAndHasNotExpired() {
        Duration expiration = Duration.ofSeconds(10);
        long now = 1_000_000L;
        com.azure.messaging.eventhubs.models.PartitionOwnership mine = ownership("me", now - 9_999);
        assertThat(EventHubsProcessConsumer.ownershipLoss(mine, "me", expiration, now))
                .isNull();
        assertThat(EventHubsProcessConsumer.ownershipLoss(ownership("me", null), "me", expiration, now))
                .isNull();
        assertThat(EventHubsProcessConsumer.ownershipLoss(ownership("me", now - 10_000), "me", expiration, now))
                .isEqualTo("this processor's ownership expired");
        assertThat(EventHubsProcessConsumer.ownershipLoss(ownership("other", now), "me", expiration, now))
                .isEqualTo("another processor owns it");
        assertThat(EventHubsProcessConsumer.ownershipLoss(ownership("", now), "me", expiration, now))
                .isEqualTo("its ownership was released");
        assertThat(EventHubsProcessConsumer.ownershipLoss(null, "me", expiration, now))
                .isEqualTo("the partition has no ownership record");
    }

    private static com.azure.messaging.eventhubs.models.PartitionOwnership ownership(String owner, Long modified) {
        return new com.azure.messaging.eventhubs.models.PartitionOwnership()
                .setFullyQualifiedNamespace("ns")
                .setEventHubName("hub")
                .setConsumerGroup("$Default")
                .setPartitionId("0")
                .setOwnerId(owner)
                .setLastModifiedTime(modified);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aRoundOfAConsumerThatWasNeverStartedFailsLoudlyAndIsCounted() {
        EventHubsProcessConsumer consumer = consumer(start().build());
        List<com.azure.messaging.eventhubs.models.Checkpoint> stored =
                new java.util.concurrent.CopyOnWriteArrayList<>();

        assertThatThrownBy(() -> consumer.onBatch(batch(
                        checkpointStore(stored, false), received("{\"orderId\":\"unstarted\",\"amount\":1}", 140))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("the consumer is not started");
        assertThat(stored).isEmpty();
        assertThat(consumer.failedRoundCount()).isEqualTo(1);
        assertThat(consumer.errorCount()).isEqualTo(1);
        assertThat(consumer.lastError()).isInstanceOf(IllegalStateException.class);
    }

    private static final String OWNER = "me";

    /** A checkpoint store of the SDK's interface that answers no checkpoint write, or records it. */
    private static com.azure.messaging.eventhubs.CheckpointStore checkpointStore(
            List<com.azure.messaging.eventhubs.models.Checkpoint> stored, boolean hang) {
        return new com.azure.messaging.eventhubs.CheckpointStore() {
            @Override
            public reactor.core.publisher.Flux<com.azure.messaging.eventhubs.models.PartitionOwnership> listOwnership(
                    String namespace, String eventHub, String consumerGroup) {
                // partition 0 is owned by "me", renewed just now
                return reactor.core.publisher.Flux.just(ownership(OWNER, System.currentTimeMillis()));
            }

            @Override
            public reactor.core.publisher.Flux<com.azure.messaging.eventhubs.models.PartitionOwnership> claimOwnership(
                    List<com.azure.messaging.eventhubs.models.PartitionOwnership> requested) {
                return reactor.core.publisher.Flux.empty();
            }

            @Override
            public reactor.core.publisher.Flux<com.azure.messaging.eventhubs.models.Checkpoint> listCheckpoints(
                    String namespace, String eventHub, String consumerGroup) {
                return reactor.core.publisher.Flux.empty();
            }

            @Override
            public reactor.core.publisher.Mono<Void> updateCheckpoint(
                    com.azure.messaging.eventhubs.models.Checkpoint checkpoint) {
                return hang
                        ? reactor.core.publisher.Mono.never()
                        : reactor.core.publisher.Mono.fromRunnable(() -> stored.add(checkpoint));
            }
        };
    }

    private static com.azure.messaging.eventhubs.models.EventBatchContext batch(
            com.azure.messaging.eventhubs.CheckpointStore store, com.azure.messaging.eventhubs.EventData... events) {
        return new com.azure.messaging.eventhubs.models.EventBatchContext(
                new com.azure.messaging.eventhubs.models.PartitionContext("ns", "hub", "$Default", "0"),
                List.of(events),
                store,
                null);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aCheckpointThatDoesNotAnswerWithinTheCheckpointTimeoutFailsTheRound() {
        EventHubsProcessConsumer consumer =
                consumer(start().checkpointTimeout(Duration.ofSeconds(1)).build());
        List<com.azure.messaging.eventhubs.models.Checkpoint> stored =
                new java.util.concurrent.CopyOnWriteArrayList<>();
        // the hanging store answers the ownership read: only the checkpoint write hangs
        consumer.useOwnership(checkpointStore(stored, true), OWNER);

        long begin = System.nanoTime();
        assertThatThrownBy(() -> consumer.onBatch(
                        batch(checkpointStore(stored, true), received("{\"orderId\":\"cp-hang\",\"amount\":1}", 110))))
                .isInstanceOf(io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsException.class)
                .hasMessageContaining("cannot store the checkpoint of partition 0")
                .hasMessageContaining("checkpoint-timeout PT1S")
                .hasMessageContaining("the round is delivered again");
        Duration took = Duration.ofNanos(System.nanoTime() - begin);

        assertThat(took).isGreaterThanOrEqualTo(Duration.ofMillis(900)).isLessThan(Duration.ofSeconds(10));
        assertThat(stored).isEmpty();
        // a failed round is counted: the client closes the partition without calling processError
        assertThat(consumer.failedRoundCount()).isEqualTo(1);
        assertThat(consumer.errorCount()).isEqualTo(1);
        assertThat(consumer.lastError()).hasMessageContaining("cannot store the checkpoint of partition 0");
        // the engine call committed before the checkpoint; the redelivery is dropped as a duplicate
        assertThat(instances("start-route")).isEqualTo(1);

        consumer.onBatch(
                batch(checkpointStore(stored, false), received("{\"orderId\":\"cp-hang\",\"amount\":1}", 110)));
        assertThat(stored).singleElement().satisfies(c -> {
            assertThat(c.getSequenceNumber()).isEqualTo(110L);
            assertThat(c.getPartitionId()).isEqualTo("0");
        });
        assertThat(instances("start-route")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void uuidAndTimestampApplicationPropertiesCorrelateAsTheirCanonicalText() {
        java.util.UUID device = java.util.UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        Instant readAt = Instant.parse("2026-12-23T10:15:30Z");
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "wait-message",
                        Variables.putValue("deviceId", device.toString()).putValue("readAt", readAt.toString()));
        InboundSubscription subscription = InboundSubscription.builder("typed")
                .eventHub("hub")
                .correlateMessage("alert")
                .correlationKey("deviceId", "property:deviceId")
                .correlationKey("readAt", "property:readAt")
                .variable("device", "property:deviceId")
                .onFailure(FailureHandling.SKIP)
                .maxAttempts(1)
                .build();
        EventHubsProcessConsumer consumer = consumer(subscription);
        com.azure.messaging.eventhubs.EventData event = received("{}", 120);
        event.getProperties().put("deviceId", device);
        event.getProperties().put("readAt", java.util.Date.from(readAt));

        consumer.handleEvents("0", List.of(event), () -> {});

        assertThat(consumer.skippedCount()).isZero();
        assertThat(consumer.handledCount()).isEqualTo(1);
        assertThat(engine.getTaskService().createTaskQuery().singleResult().getProcessInstanceId())
                .isEqualTo(waiting.getId());
        assertThat(engine.getRuntimeService().getVariable(waiting.getId(), "device"))
                .isEqualTo("123e4567-e89b-12d3-a456-426614174000");
    }
}
