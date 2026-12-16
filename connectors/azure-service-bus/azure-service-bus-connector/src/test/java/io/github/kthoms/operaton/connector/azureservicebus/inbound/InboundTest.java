/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import com.azure.messaging.servicebus.models.SubQueue;
import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusConnectorPlugin;
import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusException;
import io.github.kthoms.operaton.connector.azureservicebus.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureservicebus.EngineSupport;
import io.github.kthoms.operaton.connector.azureservicebus.ErrorDelegate;
import io.github.kthoms.operaton.connector.azureservicebus.FlakyDelegate;
import io.github.kthoms.operaton.connector.azureservicebus.RecordingDelegate;
import io.github.kthoms.operaton.connector.azureservicebus.SlowOnceDelegate;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The inbound side against the Service Bus emulator, with a real embedded engine. */
class InboundTest {

    static final AzureServiceBusConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterEach
    void stopConsumers() {
        PLUGIN.stopConsumers();
    }

    private ServiceBusProcessConsumer start(InboundSubscription subscription) {
        PLUGIN.setSubscriptions(List.of(subscription));
        PLUGIN.startConsumers(engine.getProcessEngine());
        return PLUGIN.getConsumers().get(0);
    }

    private RuntimeService runtime() {
        return engine.getRuntimeService();
    }

    private ProcessInstance byBusinessKey(String key) {
        return runtime()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(key)
                .singleResult();
    }

    private static InboundSubscription.Builder subscription(String name, String queue) {
        return InboundSubscription.builder(name).connection("azure").queue(queue);
    }

    private static List<ServiceBusReceivedMessage> deadLetters(String queue, int count) {
        return EmulatorSupport.receiveFromQueue(queue, SubQueue.DEAD_LETTER_QUEUE, count, Duration.ofSeconds(30));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aMessageStartsAProcessWithBusinessKeyAndVariablesAndIsCompleted() {
        start(subscription("orders", "in-start")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("tenant", "property:tenant")
                .variable("subject", "subject?")
                .variable("payload", "body")
                .build());

        EmulatorSupport.sendToQueue("in-start", "{\"orderId\":\"o-1\",\"amount\":42}", Map.of("tenant", "acme"), null);

        await().atMost(Duration.ofSeconds(30)).until(() -> byBusinessKey("o-1") != null);
        ProcessInstance instance = byBusinessKey("o-1");
        assertThat(runtime().getVariable(instance.getId(), "amount")).isEqualTo(42L);
        assertThat(runtime().getVariable(instance.getId(), "tenant")).isEqualTo("acme");
        assertThat(runtime().getVariable(instance.getId(), "payload")).isEqualTo("{\"orderId\":\"o-1\",\"amount\":42}");
        assertThat(runtime().getVariables(instance.getId())).doesNotContainKey("subject");
        // completed: nothing is delivered again, nothing is dead-lettered
        assertThat(EmulatorSupport.queueStaysEmpty("in-start", Duration.ofSeconds(15)))
                .isTrue();
        assertThat(runtime().createProcessInstanceQuery().count()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void textBodiesAreSupported() {
        start(subscription("text", "in-start-text")
                .startProcess("wait-task")
                .bodyFormat(BodyFormat.TEXT)
                .businessKey("body")
                .build());

        EmulatorSupport.sendToQueue("in-start-text", "plain-key");

        await().atMost(Duration.ofSeconds(30)).until(() -> byBusinessKey("plain-key") != null);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void aMessageIsCorrelatedWithAWaitingInstance() {
        start(subscription("payments", "in-correlate")
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .variable("paid", "$.amount")
                .build());
        ProcessInstance waiting = runtime().startProcessInstanceByKey("wait-message", "o-7");

        EmulatorSupport.sendToQueue("in-correlate", "{\"orderId\":\"o-7\",\"amount\":10}");

        await().atMost(Duration.ofSeconds(30))
                .until(() -> runtime()
                                .createProcessInstanceQuery()
                                .processInstanceId(waiting.getId())
                                .count()
                        == 0);
        Object paid = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(waiting.getId())
                .variableName("paid")
                .singleResult()
                .getValue();
        assertThat(paid).isEqualTo(10L);
    }

    /**
     * A correlating subscription must never start a process through a message start event of the same name: the
     * message finds no waiting instance, fails in the engine, is delivered again and, after MaxDeliveryCount, lands in
     * the dead-letter queue. No process is started.
     */
    @Test
    @Deployment(resources = {"bpmn/wait-message.bpmn", "bpmn/message-start.bpmn"})
    void aCorrelatingSubscriptionNeverStartsAProcessThroughAMessageStartEvent() {
        start(subscription("payments", "in-correlate-nostart")
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .retryBackoff(Duration.ofMillis(500))
                .build());

        EmulatorSupport.sendToQueue("in-correlate-nostart", "{\"orderId\":\"nobody-waits\"}");

        List<ServiceBusReceivedMessage> dead = deadLetters("in-correlate-nostart", 1);
        assertThat(dead)
                .singleElement()
                .satisfies(m -> assertThat(m.getDeadLetterReason()).isEqualTo("MaxDeliveryCountExceeded"));
        assertThat(runtime().createProcessInstanceQuery().count()).isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = {"bpmn/wait-message.bpmn", "bpmn/message-start.bpmn"})
    void startByMessageStartsAProcessThroughItsMessageStartEventAndNeverTouchesAWaitingInstance() {
        start(subscription("payments", "in-startmsg")
                .startByMessage("payment-received")
                .businessKey("$.orderId")
                .build());
        ProcessInstance waiting = runtime().startProcessInstanceByKey("wait-message", "o-8");

        EmulatorSupport.sendToQueue("in-startmsg", "{\"orderId\":\"o-8\"}");

        await().atMost(Duration.ofSeconds(30))
                .until(() -> runtime()
                                .createProcessInstanceQuery()
                                .processDefinitionKey("message-start")
                                .count()
                        == 1);
        assertThat(runtime()
                        .createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .isEqualTo(1);
    }

    /**
     * The engine call fails the first time: the message is held for the retry backoff, abandoned, delivered again, and
     * only then completed.
     */
    @Test
    @Deployment(resources = "bpmn/flaky-start.bpmn")
    void aFailedEngineCallLeavesTheMessageInPlaceAndTheRedeliveryCompletesItAfterTheBackoff() {
        FlakyDelegate.reset(1);
        start(subscription("flaky", "in-retry")
                .startProcess("flaky-start")
                .businessKey("$.orderId")
                .variable("deliveryCount", "deliveryCount")
                .retryBackoff(Duration.ofSeconds(3))
                .build());

        EmulatorSupport.sendToQueue("in-retry", "{\"orderId\":\"o-9\"}");

        await().atMost(Duration.ofSeconds(60)).until(() -> byBusinessKey("o-9") != null);
        assertThat(FlakyDelegate.CALLS.get()).isEqualTo(2);
        // the redelivery came only after the backoff (the lock is 10 s: an expired lock would take longer)
        long gap = FlakyDelegate.CALL_NANOS.get(1) - FlakyDelegate.CALL_NANOS.get(0);
        assertThat(Duration.ofNanos(gap)).isBetween(Duration.ofMillis(2900), Duration.ofSeconds(9));
        // the first attempt rolled back completely; the second one saw one earlier delivery (the count starts at 0)
        assertThat(runtime().createProcessInstanceQuery().count()).isEqualTo(1);
        assertThat(runtime().getVariable(byBusinessKey("o-9").getId(), "seenDeliveryCount"))
                .isEqualTo(1L);
        assertThat(EmulatorSupport.queueStaysEmpty("in-retry", Duration.ofSeconds(12)))
                .isTrue();
        assertThat(deadLettersNow("in-retry")).isEmpty();
    }

    /** An engine failure that never goes away: the message is not lost, the entity dead-letters it after 3 deliveries. */
    @Test
    @Deployment(resources = "bpmn/flaky-start.bpmn")
    void aMessageThatKeepsFailingInTheEngineEndsInTheDeadLetterQueue() {
        FlakyDelegate.reset(Integer.MAX_VALUE);
        start(subscription("flaky", "in-engine-failure")
                .startProcess("flaky-start")
                .businessKey("$.orderId")
                .retryBackoff(Duration.ofSeconds(1))
                .build());

        EmulatorSupport.sendToQueue("in-engine-failure", "{\"orderId\":\"o-10\"}");

        assertThat(deadLetters("in-engine-failure", 1))
                .singleElement()
                .satisfies(m -> assertThat(m.getDeadLetterReason()).isEqualTo("MaxDeliveryCountExceeded"));
        assertThat(FlakyDelegate.CALLS.get()).isEqualTo(3);
        // MaxDeliveryCount counts deliveries; the backoff spaces them in time
        for (int i = 1; i < 3; i++) {
            assertThat(Duration.ofNanos(FlakyDelegate.CALL_NANOS.get(i) - FlakyDelegate.CALL_NANOS.get(i - 1)))
                    .isGreaterThanOrEqualTo(Duration.ofMillis(950));
        }
        assertThat(runtime().createProcessInstanceQuery().count()).isZero();
    }

    /** A stop ends a retry backoff at once: the message is abandoned and available again right away. */
    @Test
    @Deployment(resources = "bpmn/flaky-start.bpmn")
    void aStopEndsTheRetryBackoffAndAbandonsTheMessage() {
        FlakyDelegate.reset(Integer.MAX_VALUE);
        start(subscription("backoff", "in-backoff-stop")
                .startProcess("flaky-start")
                .businessKey("$.orderId")
                .retryBackoff(Duration.ofSeconds(60))
                .build());
        EmulatorSupport.sendToQueue("in-backoff-stop", "{\"orderId\":\"o-12\"}");
        await().atMost(Duration.ofSeconds(30)).until(() -> FlakyDelegate.CALLS.get() == 1);

        long begin = System.nanoTime();
        PLUGIN.stopConsumers();

        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(10));
        // abandoned, not left to its lock: available again at once, with one earlier delivery
        assertThat(EmulatorSupport.receiveFromQueue("in-backoff-stop", 1, Duration.ofSeconds(5)))
                .singleElement()
                .satisfies(m -> assertThat(m.getDeliveryCount()).isEqualTo(1));
    }

    /**
     * Several messages of one session are handled one after another, in order, also when one of them fails in the
     * engine and is delivered again: the session's later messages wait for it.
     */
    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void theMessagesOfOneSessionAreHandledInOrderAlsoAfterAnEngineFailure() {
        RecordingDelegate.reset(2);
        start(subscription("ordered", "in-session-order")
                .sessions(true)
                .maxConcurrentSessions(4)
                .retryBackoff(Duration.ofSeconds(1))
                .startProcess("recording-start")
                .businessKey("$.orderId")
                .variable("n", "$.n")
                .build());

        for (int n = 0; n < 5; n++) {
            EmulatorSupport.sendToQueue(
                    "in-session-order", "{\"orderId\":\"so-" + n + "\",\"n\":" + n + "}", Map.of(), "order-1");
        }

        await().atMost(Duration.ofSeconds(60)).until(() -> RecordingDelegate.SUCCEEDED.size() == 5);
        assertThat(RecordingDelegate.SUCCEEDED).containsExactly(0L, 1L, 2L, 3L, 4L);
        assertThat(RecordingDelegate.ATTEMPTS).containsExactly(0L, 1L, 2L, 2L, 3L, 4L);
        assertThat(runtime().createProcessInstanceQuery().count()).isEqualTo(5);
    }

    /**
     * An Error from the engine call (here a LinkageError of a delegate) is handled like an engine failure: the message
     * is abandoned after the backoff, not left to its lock, and the consumer keeps running. (Rethrown to the client, a
     * LinkageError kills Reactor's scheduler worker and the consumer stops receiving.)
     */
    @Test
    @Deployment(resources = "bpmn/error-start.bpmn")
    void anErrorInTheEngineCallAbandonsTheMessageAndTheConsumerGoesOn() {
        ErrorDelegate.reset();
        ServiceBusProcessConsumer consumer = start(subscription("error", "in-error")
                .startProcess("error-start")
                .businessKey("$.orderId")
                .retryBackoff(Duration.ofSeconds(1))
                .build());

        EmulatorSupport.sendToQueue("in-error", "{\"orderId\":\"o-13\"}");

        await().atMost(Duration.ofSeconds(60)).until(() -> byBusinessKey("o-13") != null);
        assertThat(ErrorDelegate.CALL_NANOS).hasSize(2);
        // the lock of the test entities is 10 s; an unsettled message would come back only after it
        assertThat(Duration.ofNanos(ErrorDelegate.CALL_NANOS.get(1) - ErrorDelegate.CALL_NANOS.get(0)))
                .isLessThan(Duration.ofSeconds(8));
        assertThat(consumer.isRunning()).isTrue();
    }

    /**
     * A settlement that fails (the lock expired while the engine call ran, with lock renewal off) is logged and the
     * message is delivered again: the engine call runs twice, which is the documented at-least-once case.
     */
    @Test
    @Deployment(resources = "bpmn/slow-once-start.bpmn")
    void aCompletionAfterTheLockExpiredFailsAndTheMessageIsDeliveredAgain() {
        SlowOnceDelegate.CALLS.set(0);
        start(subscription("lock", "in-lock-lost")
                .startProcess("slow-once-start")
                .businessKey("$.orderId")
                .maxLockRenewal(Duration.ZERO)
                .retryBackoff(Duration.ZERO)
                .build());

        EmulatorSupport.sendToQueue("in-lock-lost", "{\"orderId\":\"o-14\"}");

        await().atMost(Duration.ofSeconds(60)).until(() -> SlowOnceDelegate.CALLS.get() == 2);
        await().atMost(Duration.ofSeconds(30))
                .until(() -> runtime()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("o-14")
                                .count()
                        == 2);
        assertThat(EmulatorSupport.queueStaysEmpty("in-lock-lost", Duration.ofSeconds(12)))
                .isTrue();
        assertThat(deadLettersNow("in-lock-lost")).isEmpty();
    }

    /**
     * Messages fetched ahead (prefetch) but not yet handed to a handler when the consumer stops are not settled by the
     * connector: they become available again when their lock expires, as the README says.
     */
    @Test
    @Deployment(resources = "bpmn/blocked-send.bpmn")
    void prefetchedMessagesComeBackAfterAStop() throws Exception {
        io.github.kthoms.operaton.connector.azureservicebus.BlockingDelegate.reset();
        for (int i = 0; i < 3; i++) {
            EmulatorSupport.sendToQueue("in-prefetch-stop", "{\"n\":" + i + "}");
        }
        start(subscription("prefetch", "in-prefetch-stop")
                .startProcess("blocked-send")
                .variable("queue", "const:in-prefetch-stop-unused")
                .variable("payload", "body")
                .prefetchCount(5)
                .build());
        assertThat(io.github.kthoms.operaton.connector.azureservicebus.BlockingDelegate.entered.await(
                        30, TimeUnit.SECONDS))
                .isTrue();

        Thread stopper = new Thread(PLUGIN::stopConsumers, "test-stopper");
        stopper.start();
        Thread.sleep(500);
        // the engine call in progress fails (its send names a queue that does not exist) and is abandoned
        io.github.kthoms.operaton.connector.azureservicebus.BlockingDelegate.release.countDown();
        stopper.join(60_000);
        assertThat(stopper.isAlive()).isFalse();

        // none of the three is lost: each is delivered again (the two prefetched ones once their lock expired)
        assertThat(EmulatorSupport.receiveFromQueue("in-prefetch-stop", 3, Duration.ofSeconds(40)))
                .hasSize(3);
        assertThat(runtime().createProcessInstanceQuery().count()).isZero();
    }

    /** The engine's business key column holds 255 characters: 255 is stored, 256 is poison at once. */
    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aBusinessKeyLongerThanTheEngineColumnIsPoison() {
        start(subscription("longkey", "in-long-key")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .build());
        String fits = "k".repeat(255);

        EmulatorSupport.sendToQueue("in-long-key", "{\"orderId\":\"" + "k".repeat(256) + "\"}");
        EmulatorSupport.sendToQueue("in-long-key", "{\"orderId\":\"" + fits + "\"}");

        assertThat(deadLetters("in-long-key", 1)).singleElement().satisfies(m -> {
            assertThat(m.getDeadLetterReason()).isEqualTo("operaton-mapping-failure");
            assertThat(m.getDeadLetterErrorDescription())
                    .contains("256 characters, the limit is 255")
                    .doesNotContain("kkkkkkkkkk");
            assertThat(m.getDeliveryCount()).isZero();
        });
        await().atMost(Duration.ofSeconds(30)).until(() -> byBusinessKey(fits) != null);
        assertThat(runtime().createProcessInstanceQuery().count()).isEqualTo(1);
    }

    /** A correlation value longer than any stored variable can never match: poison at once, not redelivered. */
    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void aCorrelationValueLongerThanTheVariableLimitIsPoison() {
        start(subscription("longcorr", "in-long-corr")
                .correlateMessage("payment-received")
                .correlationKey("ref", "$.ref")
                // not the whole body: it would hit the variable limit before the correlation key does
                .variable("received", "const:yes")
                .build());
        ProcessInstance waiting =
                runtime().startProcessInstanceByKey("wait-message", "o-15", Map.of("ref", "r".repeat(2000)));

        EmulatorSupport.sendToQueue("in-long-corr", "{\"ref\":\"" + "r".repeat(2001) + "\"}");

        assertThat(deadLetters("in-long-corr", 1)).singleElement().satisfies(m -> {
            assertThat(m.getDeadLetterReason()).isEqualTo("operaton-mapping-failure");
            assertThat(m.getDeadLetterErrorDescription())
                    .contains("correlation key 'ref' has 2001 characters, the limit is 2000 (string-variable-limit)");
            assertThat(m.getDeliveryCount()).isZero();
        });
        assertThat(runtime()
                        .createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .isEqualTo(1);
    }

    /** A body of exactly max-body-bytes is accepted, one byte more is poison before it is decoded; the body is not named. */
    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aBodyOverMaxBodyBytesIsPoisonAndOneAtTheCapIsAccepted() {
        start(subscription("bodycap", "in-body-cap")
                .startProcess("wait-task")
                .businessKey("$.k")
                .maxBodyBytes(64)
                .build());
        String atCap = "{\"k\":\"" + "a".repeat(56) + "\"}";
        String overCap = "{\"k\":\"" + "b".repeat(57) + "\"}";
        assertThat(atCap.getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(64);
        assertThat(overCap.getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(65);

        EmulatorSupport.sendToQueue("in-body-cap", overCap);
        EmulatorSupport.sendToQueue("in-body-cap", atCap);

        assertThat(deadLetters("in-body-cap", 1)).singleElement().satisfies(m -> {
            assertThat(m.getDeadLetterReason()).isEqualTo("operaton-mapping-failure");
            assertThat(m.getDeadLetterErrorDescription())
                    .contains("the body has 65 bytes, more than max-body-bytes (64)")
                    .doesNotContain("bbbbbbbbbb");
            assertThat(m.getDeliveryCount()).isZero();
        });
        await().atMost(Duration.ofSeconds(30)).until(() -> byBusinessKey("a".repeat(56)) != null);
        assertThat(runtime().createProcessInstanceQuery().count()).isEqualTo(1);
    }

    private static List<ServiceBusReceivedMessage> deadLettersNow(String queue) {
        return EmulatorSupport.receiveFromQueue(queue, SubQueue.DEAD_LETTER_QUEUE, 1, Duration.ofSeconds(3));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aPoisonMessageIsDeadLetteredWithReasonAndWithoutPayloadInTheDescription() {
        start(subscription("poison", "in-poison-dlq")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .build());

        EmulatorSupport.sendToQueue("in-poison-dlq", "{\"secret\": hunter2}");

        List<ServiceBusReceivedMessage> dead = deadLetters("in-poison-dlq", 1);
        assertThat(dead).singleElement().satisfies(m -> {
            assertThat(m.getDeadLetterReason()).isEqualTo("operaton-mapping-failure");
            assertThat(m.getDeadLetterErrorDescription())
                    .contains("not valid JSON")
                    .doesNotContain("hunter2");
            assertThat(m.getBody().toString()).contains("hunter2");
        });
        assertThat(runtime().createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aPoisonMessageCanBeDropped() {
        start(subscription("poison", "in-poison-drop")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .onPoison(PoisonHandling.DROP)
                .build());

        EmulatorSupport.sendToQueue("in-poison-drop", "not json");

        await().atMost(Duration.ofSeconds(30))
                .until(() -> PLUGIN.getConsumers().get(0).isRunning());
        assertThat(EmulatorSupport.queueStaysEmpty("in-poison-drop", Duration.ofSeconds(10)))
                .isTrue();
        assertThat(deadLettersNow("in-poison-drop")).isEmpty();
        assertThat(runtime().createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aPoisonMessageCanBeAbandonedUntilTheEntityDeadLettersIt() {
        start(subscription("poison", "in-poison-abandon")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .onPoison(PoisonHandling.ABANDON)
                .build());

        EmulatorSupport.sendToQueue("in-poison-abandon", "not json");

        assertThat(deadLetters("in-poison-abandon", 1))
                .singleElement()
                .satisfies(m -> assertThat(m.getDeadLetterReason()).isEqualTo("MaxDeliveryCountExceeded"));
    }

    /**
     * The default limit is 2000: a value of exactly 2000 characters is stored as a string; one more needs the JSON
     * serializer, which this engine lacks, so the message is poison with the reason (see
     * StringVariableLimitInboundTest for the engine with Spin JSON).
     */
    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aValueOfExactlyTheDefaultLimitIsStoredByTheEngine() {
        start(subscription("exact", "in-var-2000")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("note", "$.note")
                .build());

        EmulatorSupport.sendToQueue("in-var-2000", "{\"orderId\":\"o-2000\",\"note\":\"" + "x".repeat(2000) + "\"}");

        await().atMost(Duration.ofSeconds(30)).until(() -> byBusinessKey("o-2000") != null);
        assertThat((String) runtime().getVariable(byBusinessKey("o-2000").getId(), "note"))
                .hasSize(2000);
        assertThat(deadLettersNow("in-var-2000")).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void withoutAJsonSerializerAValueOneCharacterOverTheDefaultLimitIsPoisonAndNeverStartsAProcess() {
        start(subscription("over", "in-var-2001")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("note", "$.note")
                .build());

        EmulatorSupport.sendToQueue("in-var-2001", "{\"orderId\":\"o-2001\",\"note\":\"" + "x".repeat(2001) + "\"}");

        assertThat(deadLetters("in-var-2001", 1)).singleElement().satisfies(m -> {
            assertThat(m.getDeadLetterReason()).isEqualTo("operaton-mapping-failure");
            assertThat(m.getDeadLetterErrorDescription())
                    .contains("variable 'note' cannot be stored")
                    .contains("a text of 2001 characters (more than 2000, the string-variable-limit)")
                    .contains("operaton-spin-dataformat-json-jackson")
                    .doesNotContain("xxxxxxxxxx");
        });
        assertThat(runtime().createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aMissingBusinessKeyIsPoisonAndNeverStartsAProcessWithoutIt() {
        start(subscription("nokey", "in-missing-key")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .build());

        EmulatorSupport.sendToQueue("in-missing-key", "{\"other\":1}");

        assertThat(deadLetters("in-missing-key", 1))
                .singleElement()
                .satisfies(m -> assertThat(m.getDeadLetterErrorDescription()).contains("yields no value"));
        assertThat(runtime().createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aTopicSubscriptionIsConsumed() {
        start(InboundSubscription.builder("topic")
                .connection("azure")
                .topicSubscription("in-topic", "in-topic-sub")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("entity", "entity")
                .build());

        EmulatorSupport.sendToTopic("in-topic", "{\"orderId\":\"t-1\"}");

        await().atMost(Duration.ofSeconds(30)).until(() -> byBusinessKey("t-1") != null);
        assertThat(runtime().getVariable(byBusinessKey("t-1").getId(), "entity"))
                .isEqualTo("in-topic/in-topic-sub");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aSessionEnabledEntityIsConsumed() {
        start(subscription("sessions", "in-session")
                .sessions(true)
                .maxConcurrentSessions(2)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("session", "sessionId")
                .build());

        EmulatorSupport.sendToQueue("in-session", "{\"orderId\":\"s-1\"}", Map.of(), "customer-7");

        await().atMost(Duration.ofSeconds(30)).until(() -> byBusinessKey("s-1") != null);
        assertThat(runtime().getVariable(byBusinessKey("s-1").getId(), "session"))
                .isEqualTo("customer-7");
    }

    @Test
    void aMissingQueueFailsTheStartLoudly() {
        PLUGIN.setSubscriptions(List.of(subscription("missing", "no-such-queue")
                .startProcess("wait-task")
                .build()));

        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(AzureServiceBusException.class)
                .hasMessageContaining("Cannot read queue 'no-such-queue'")
                .hasMessageContaining("connection 'azure'");
        assertThat(PLUGIN.getConsumers()).isEmpty();
    }

    @Test
    void aMissingSubscriptionOfATopicFailsTheStartLoudly() {
        PLUGIN.setSubscriptions(List.of(InboundSubscription.builder("missing")
                .connection("azure")
                .topicSubscription("in-topic", "no-such-subscription")
                .startProcess("wait-task")
                .build()));

        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(AzureServiceBusException.class)
                .hasMessageContaining("Cannot read subscription 'no-such-subscription' of topic 'in-topic'");
    }
}
