/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.nats.EngineSupport;
import io.github.kthoms.operaton.connector.nats.NatsConnectorPlugin;
import io.github.kthoms.operaton.connector.nats.NatsTestServer;
import io.nats.client.JetStreamApiException;
import io.nats.client.Message;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.ConsumerInfo;
import io.nats.client.impl.Headers;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The inbound side against an embedded engine and a real NATS server with JetStream. */
class InboundTest {

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private NatsProcessConsumer consumer;

    @AfterEach
    void stop() {
        if (consumer != null) {
            consumer.close();
        }
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    /** A stream with its subject, a durable consumer name and a stream for the dead letters. */
    record Setup(String stream, String subject, String durable, String dlqStream, String dlqSubject) {}

    private static Setup setup() {
        String id = NatsTestServer.unique("t");
        String subject = "orders." + id;
        String dlq = "dlq." + id;
        return new Setup(
                NatsTestServer.createStream("orders", subject),
                subject,
                "engine-" + id,
                NatsTestServer.createStream("dlq", dlq),
                dlq);
    }

    private NatsProcessConsumer start(NatsSubscription subscription) {
        consumer = NatsProcessConsumer.create(
                subscription, PLUGIN.getServers().get("main"), engine.getRuntimeService(), Duration.ofSeconds(10));
        consumer.start();
        return consumer;
    }

    private static NatsSubscription.Builder subscription(Setup s) {
        return NatsSubscription.builder("sub-" + s.durable()).stream(s.stream())
                .durable(s.durable())
                .filterSubject(s.subject())
                .deadLetterSubject(s.dlqSubject())
                .ackWait(Duration.ofSeconds(5))
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(400));
    }

    private static NatsSubscription.Builder startOrders(Setup s) {
        return subscription(s)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("customer", "$.customer.name")
                .variable("trace", "header:traceparent?")
                .variable("subject", "subject")
                .variable("deliveryCount", "deliveryCount")
                .variable("streamSequence", "streamSequence");
    }

    private static ConsumerInfo info(Setup s) {
        try {
            return NatsTestServer.management().getConsumerInfo(s.stream(), s.durable());
        } catch (IOException | JetStreamApiException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void awaitAcknowledged(Setup s, long streamSequence) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            ConsumerInfo info = info(s);
            assertThat(info.getAckFloor().getStreamSequence()).isEqualTo(streamSequence);
            assertThat(info.getNumAckPending()).isZero();
        });
    }

    private void awaitInstance(String businessKey) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey(businessKey)
                                .count())
                        .isEqualTo(1));
    }

    private static void publish(Setup s, String body, Map<String, String> headers) {
        Headers natsHeaders = new Headers();
        headers.forEach(natsHeaders::add);
        try {
            NatsTestServer.jetStream().publish(s.subject(), natsHeaders, body.getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JetStreamApiException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Message> deadLetters(Setup s) {
        return NatsTestServer.read(s.dlqStream(), s.dlqSubject(), Duration.ofSeconds(3));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageStartsAProcessWithMappedBusinessKeyAndVariablesAndIsAcknowledged() {
        Setup s = setup();
        start(startOrders(s).build());

        publish(
                s,
                "{\"orderId\":\"o-1\",\"amount\":250,\"customer\":{\"name\":\"alice\"}}",
                Map.of("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));

        awaitInstance("o-1");
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                .containsEntry("amount", 250L)
                .containsEntry("customer", "alice")
                .containsEntry("subject", s.subject())
                .containsEntry("deliveryCount", 1L)
                .containsEntry("streamSequence", 1L)
                .containsEntry("trace", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        awaitAcknowledged(s, 1);
        assertThat(info(s).getRedelivered()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageThatIsNotJsonIsDeadLetteredWithItsReasonAndAcknowledged() {
        Setup s = setup();
        start(startOrders(s).build());

        publish(s, "plain text, not json", Map.of("X-Origin", "test"));

        List<Message> dead = deadLetters(s);
        assertThat(dead).hasSize(1);
        Message letter = dead.get(0);
        assertThat(new String(letter.getData(), StandardCharsets.UTF_8)).isEqualTo("plain text, not json");
        assertThat(letter.getHeaders().getFirst(NatsProcessConsumer.DLT_REASON)).contains("not valid JSON");
        assertThat(letter.getHeaders().getFirst(NatsProcessConsumer.DLT_SUBSCRIPTION))
                .isEqualTo("sub-" + s.durable());
        assertThat(letter.getHeaders().getFirst(NatsProcessConsumer.DLT_ORIGINAL_SUBJECT))
                .isEqualTo(s.subject());
        assertThat(letter.getHeaders().getFirst(NatsProcessConsumer.DLT_ORIGINAL_STREAM))
                .isEqualTo(s.stream());
        assertThat(letter.getHeaders().getFirst(NatsProcessConsumer.DLT_ORIGINAL_SEQUENCE))
                .isEqualTo("1");
        assertThat(letter.getHeaders().getFirst("X-Origin")).isEqualTo("test");
        awaitAcknowledged(s, 1);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    /**
     * The reason names the mapping source, which here has non-ASCII text; the client library refuses such a header
     * value. The message must be dead-lettered once (reason encoded), not negatively acknowledged forever.
     */
    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aDeadLetterReasonWithNonAsciiTextIsDeadLetteredOnceAndAcknowledged() {
        Setup s = setup();
        start(subscription(s)
                .startProcess("wait-task")
                .variable("size", "$.gr\u00f6\u00dfe")
                .build());

        publish(s, "{\"orderId\":\"o-9\"}", Map.of());

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(NatsTestServer.messages(s.dlqStream())).isEqualTo(1));
        awaitAcknowledged(s, 1);
        List<Message> dead = deadLetters(s);
        assertThat(dead).hasSize(1);
        String reason = io.github.kthoms.operaton.connector.nats.internal.HeaderValues.decode(
                dead.get(0).getHeaders().getFirst(NatsProcessConsumer.DLT_REASON));
        assertThat(reason).contains("gr\u00f6\u00dfe");
        assertThat(dead.get(0).getHeaders().getFirst(NatsProcessConsumer.DLT_REASON))
                .as("the header itself is printable ASCII")
                .matches("[\\x20-\\x7E]+");
        assertThat(info(s).getDelivered().getConsumerSequence())
                .as("one delivery: never negatively acknowledged")
                .isEqualTo(1);
        assertThat(info(s).getRedelivered()).isZero();
        // never more than one copy, also after the redelivery window
        await().during(Duration.ofSeconds(2))
                .atMost(Duration.ofSeconds(4))
                .untilAsserted(
                        () -> assertThat(NatsTestServer.messages(s.dlqStream())).isEqualTo(1));
    }

    private static final String KEY = "M\u00fcller-1 100% a+b";

    /** The engine publishes with processHeaders; a subscription reads the business key back from the header. */
    private void publishWithBusinessKey(Setup s) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "publish-connector",
                        KEY,
                        Variables.putValue("subject", s.subject())
                                .putValue("payload", Map.of("a", 1))
                                .putValue("jetStream", true)
                                .putValue("stream", s.stream()));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"header:Operaton-Business-Key", "header-decoded:Operaton-Business-Key"})
    @Deployment(resources = {"bpmn/publish-connector.bpmn", "bpmn/wait-task.bpmn"})
    void aBusinessKeyPublishedByTheConnectorStartsTheProcessWithTheSameBusinessKey(String source) {
        Setup s = setup();
        start(subscription(s).startProcess("wait-task").businessKey(source).build());

        publishWithBusinessKey(s);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processDefinitionKey("wait-task")
                                .processInstanceBusinessKey(KEY)
                                .count())
                        .isEqualTo(1));
        awaitAcknowledged(s, 1);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"header:Operaton-Business-Key", "header-decoded:Operaton-Business-Key"})
    @Deployment(resources = {"bpmn/publish-connector.bpmn", "bpmn/wait-message.bpmn"})
    void aBusinessKeyPublishedByTheConnectorCorrelatesToTheWaitingInstance(String source) {
        Setup s = setup();
        start(subscription(s)
                .correlateMessage("payment-received")
                .businessKey(source)
                .build());
        ProcessInstance waiting =
                engine.getRuntimeService().startProcessInstanceByKey("wait-message", KEY, Variables.createVariables());

        publishWithBusinessKey(s);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(waiting.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
        awaitAcknowledged(s, 1);
        assertThat(NatsTestServer.messages(s.dlqStream()))
                .as("nothing dead-lettered")
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void bodyThatIsNotUtf8AndBodyOverTheLimitAreDeadLettered() {
        Setup s = setup();
        start(startOrders(s).maxBodyBytes(64).build());

        try {
            NatsTestServer.jetStream().publish(s.subject(), new byte[] {(byte) 0xff, (byte) 0xfe});
            NatsTestServer.jetStream().publish(s.subject(), "x".repeat(65).getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JetStreamApiException e) {
            throw new IllegalStateException(e);
        }

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(NatsTestServer.messages(s.dlqStream())).isEqualTo(2));
        List<String> reasons = deadLetters(s).stream()
                .map(m -> m.getHeaders().getFirst(NatsProcessConsumer.DLT_REASON))
                .toList();
        assertThat(reasons).anyMatch(r -> r.contains("not valid UTF-8"));
        assertThat(reasons).anyMatch(r -> r.contains("more than maxBodyBytes"));
        awaitAcknowledged(s, 2);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageCorrelatesWithBusinessKeyAndCorrelationKeys() {
        Setup s = setup();
        start(subscription(s)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .correlationKey("customer", "$.customer")
                .variable("paid", "$.amount")
                .build());
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "o-9", Variables.putValue("customer", "alice"));

        publish(s, "{\"orderId\":\"o-9\",\"customer\":\"alice\",\"amount\":12}", Map.of());

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(waiting.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
        awaitAcknowledged(s, 1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void aMessageIsNotAcknowledgedWhileTheEngineCallFailsAndTheRetryDoesNotCauseARedelivery() {
        Setup s = setup();
        // nobody waits for the message, so the engine call fails on every attempt; the ack wait of one second is
        // much shorter than the retries last, so only the in-progress signals keep the server from redelivering
        start(subscription(s)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .ackWait(Duration.ofSeconds(1))
                .maxAttempts(1000)
                .build());

        publish(s, "{\"orderId\":\"late\"}", Map.of());

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(info(s).getNumAckPending()).isEqualTo(1));
        await().during(Duration.ofMillis(3500)).atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            ConsumerInfo info = info(s);
            assertThat(info.getNumAckPending()).isEqualTo(1);
            assertThat(info.getAckFloor().getStreamSequence()).isZero();
            assertThat(info.getRedelivered()).as("no redelivery while retrying").isZero();
            assertThat(NatsTestServer.messages(s.dlqStream())).isZero();
        });

        // the process starts to wait: the next retry succeeds and the message is acknowledged
        engine.getRuntimeService().startProcessInstanceByKey("wait-message", "late");
        awaitAcknowledged(s, 1);
        assertThat(info(s).getRedelivered()).isZero();
        assertThat(info(s).getDelivered().getConsumerSequence()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageWhoseEngineCallKeepsFailingIsDeadLetteredAfterTheLastAttempt() {
        Setup s = setup();
        start(subscription(s)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .maxAttempts(2)
                .build());

        publish(s, "{\"orderId\":\"nobody\"}", Map.of());

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(NatsTestServer.messages(s.dlqStream())).isEqualTo(1));
        assertThat(deadLetters(s).get(0).getHeaders().getFirst(NatsProcessConsumer.DLT_REASON))
                .contains("the engine call failed 2 times");
        awaitAcknowledged(s, 1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void terminateDropsAPoisonMessageWithoutRedeliveryOrDeadLetter() {
        Setup s = setup();
        start(startOrders(s)
                .onPoison(PoisonHandling.TERMINATE)
                .deadLetterSubject(null)
                .build());

        publish(s, "not json", Map.of());

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(info(s).getNumAckPending()).isZero());
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(info(s).getDelivered().getConsumerSequence()).isEqualTo(1);
            assertThat(NatsTestServer.messages(s.dlqStream())).isZero();
        });
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void rejectLeavesRedeliveryToTheConsumerUntilItsMaxDeliver() {
        Setup s = setup();
        start(startOrders(s)
                .onPoison(PoisonHandling.REJECT)
                .deadLetterSubject(null)
                .maxDeliver(3)
                .build());

        publish(s, "not json", Map.of());

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() ->
                        assertThat(info(s).getDelivered().getConsumerSequence()).isEqualTo(3));
        await().during(Duration.ofSeconds(2))
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() ->
                        assertThat(info(s).getDelivered().getConsumerSequence()).isEqualTo(3));
        assertThat(NatsTestServer.messages(s.dlqStream())).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonWhoseDeadLetterCannotBePublishedIsNotAcknowledged() throws Exception {
        Setup s = setup();
        start(startOrders(s).build());
        NatsTestServer.management().deleteStream(s.dlqStream());

        publish(s, "not json", Map.of());

        // every delivery fails to dead-letter and is negatively acknowledged: the message is never lost
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            ConsumerInfo info = info(s);
            assertThat(info.getDelivered().getConsumerSequence()).isGreaterThanOrEqualTo(2);
            assertThat(info.getAckFloor().getStreamSequence()).isZero();
        });
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void concurrentWorkersProcessEveryMessageOnce() {
        Setup s = setup();
        start(startOrders(s).concurrency(3).build());

        for (int i = 0; i < 20; i++) {
            publish(s, "{\"orderId\":\"c-%d\",\"amount\":%d,\"customer\":{\"name\":\"n\"}}".formatted(i, i), Map.of());
        }

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .count())
                        .isEqualTo(20));
        Set<String> keys = new HashSet<>();
        engine.getRuntimeService().createProcessInstanceQuery().list().forEach(i -> keys.add(i.getBusinessKey()));
        assertThat(keys).hasSize(20);
        awaitAcknowledged(s, 20);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void backlogIsProcessedAtStartAndNewDeliversOnlyLaterMessages() {
        Setup backlog = setup();
        for (int i = 0; i < 3; i++) {
            publish(
                    backlog,
                    "{\"orderId\":\"b-%d\",\"amount\":1,\"customer\":{\"name\":\"n\"}}".formatted(i),
                    Map.of());
        }
        start(startOrders(backlog).build());
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("b-2")
                                .count())
                        .isEqualTo(1));
        awaitAcknowledged(backlog, 3);
        consumer.close();

        Setup fresh = setup();
        publish(fresh, "{\"orderId\":\"old\",\"amount\":1,\"customer\":{\"name\":\"n\"}}", Map.of());
        start(startOrders(fresh).deliverFrom(DeliverFrom.NEW).build());
        publish(fresh, "{\"orderId\":\"new\",\"amount\":1,\"customer\":{\"name\":\"n\"}}", Map.of());
        awaitInstance("new");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("old")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void bindUsesAConsumerThatAlreadyExists() throws Exception {
        Setup s = setup();
        NatsTestServer.management()
                .addOrUpdateConsumer(
                        s.stream(),
                        ConsumerConfiguration.builder()
                                .durable(s.durable())
                                .ackPolicy(AckPolicy.Explicit)
                                .filterSubject(s.subject())
                                .build());
        start(startOrders(s).filterSubject(null).bind(true).build());

        publish(s, "{\"orderId\":\"bound\",\"amount\":1,\"customer\":{\"name\":\"n\"}}", Map.of());

        awaitInstance("bound");
        awaitAcknowledged(s, 1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void theWorkerRecreatesAConsumerThatWasDeletedAndSurvivesAReconnect() throws Exception {
        Setup s = setup();
        start(startOrders(s).deliverFrom(DeliverFrom.NEW).build());
        publish(s, "{\"orderId\":\"r-1\",\"amount\":1,\"customer\":{\"name\":\"n\"}}", Map.of());
        awaitInstance("r-1");

        NatsTestServer.management().deleteConsumer(s.stream(), s.durable());
        await().atMost(Duration.ofSeconds(20))
                .ignoreExceptions()
                .untilAsserted(() -> assertThat(info(s)).isNotNull());
        publish(s, "{\"orderId\":\"r-2\",\"amount\":1,\"customer\":{\"name\":\"n\"}}", Map.of());
        awaitInstance("r-2");

        PLUGIN.getServers().get("main").connection().forceReconnect();
        publish(s, "{\"orderId\":\"r-3\",\"amount\":1,\"customer\":{\"name\":\"n\"}}", Map.of());
        awaitInstance("r-3");
        assertThat(consumer.isRunning()).isTrue();
        assertThat(consumer.failures()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/blocking-task.bpmn")
    void shutdownWaitsForTheMessageInProgressAndAcknowledgesIt() throws Exception {
        BlockingDelegate.reset();
        Setup s = setup();
        start(subscription(s).startProcess("blocking-task").build());

        publish(s, "{\"orderId\":\"blocked\"}", Map.of());
        assertThat(BlockingDelegate.entered.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> closing = CompletableFuture.runAsync(consumer::close);
        Thread.sleep(500);
        assertThat(closing).as("close waits for the message in progress").isNotDone();

        BlockingDelegate.release.countDown();
        closing.get(10, TimeUnit.SECONDS);
        awaitAcknowledged(s, 1);
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(consumer.isRunning()).isFalse();
    }

    @Test
    void startFailsLoudlyForAnUnknownStream() {
        Setup s = setup();
        NatsProcessConsumer unknown = NatsProcessConsumer.create(
                startOrders(s).stream("NO_SUCH_STREAM").build(),
                PLUGIN.getServers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));

        assertThatThrownBy(unknown::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NO_SUCH_STREAM")
                .hasMessageContaining("cannot consume");
        assertThat(unknown.isRunning()).isFalse();
    }

    @Test
    void startFailsLoudlyWhenNoStreamStoresTheDeadLetterSubject() {
        Setup s = setup();
        NatsProcessConsumer consumer = NatsProcessConsumer.create(
                startOrders(s).deadLetterSubject("nobody.stores.this").build(),
                PLUGIN.getServers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));

        assertThatThrownBy(consumer::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no stream stores the dead-letter subject 'nobody.stores.this'");
    }

    @Test
    void startFailsLoudlyWhenTheBoundConsumerDoesNotExist() {
        Setup s = setup();
        NatsProcessConsumer consumer = NatsProcessConsumer.create(
                startOrders(s).filterSubject(null).bind(true).build(),
                PLUGIN.getServers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));

        assertThatThrownBy(consumer::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(s.durable());
    }

    @Test
    void aConsumerCannotBeStartedTwice() {
        Setup s = setup();
        start(startOrders(s).build());

        assertThatThrownBy(consumer::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already started");
    }

    @Test
    void anUnreachableServerDoesNotFailTheStartAndTheWorkersKeepTrying() {
        NatsConnectorPlugin offline = new NatsConnectorPlugin();
        offline.setServers(Map.of(
                "main",
                io.github.kthoms.operaton.connector.nats.server.ServerConfig.builder("main")
                        .url("nats://localhost:1")
                        .connectionTimeout(Duration.ofSeconds(1))
                        .recoveryInterval(Duration.ofMillis(300))
                        .build()));
        Setup s = setup();
        NatsProcessConsumer waiting = NatsProcessConsumer.create(
                startOrders(s).build(),
                offline.getServers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));
        try {
            waiting.start();

            assertThat(waiting.isRunning()).isTrue();
            assertThat(waiting.failures()).isEmpty();
        } finally {
            waiting.close();
            offline.close();
        }
        assertThat(waiting.isRunning()).isFalse();
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void anOptionalBusinessKeyThatIsMissingDeadLettersInsteadOfCorrelatingWithAnyInstance() {
        Setup s = setup();
        start(subscription(s)
                .correlateMessage("payment-received")
                .businessKey("$.orderId?")
                .build());
        ProcessInstance waiting = engine.getRuntimeService().startProcessInstanceByKey("wait-message", "o-77");

        publish(s, "{\"amount\":1}", Map.of());

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(NatsTestServer.messages(s.dlqStream())).isEqualTo(1));
        assertThat(deadLetters(s).get(0).getHeaders().getFirst(NatsProcessConsumer.DLT_REASON))
                .contains("business key")
                .contains("not correlated");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .as("the waiting instance was not correlated")
                .isEqualTo(1);
        awaitAcknowledged(s, 1);
    }

    @Test
    void aBoundConsumerWhoseFilterMatchesTheDeadLetterSubjectFailsTheStart() throws Exception {
        Setup s = setup();
        NatsTestServer.management()
                .addOrUpdateConsumer(
                        s.stream(),
                        ConsumerConfiguration.builder()
                                .durable(s.durable())
                                .ackPolicy(AckPolicy.Explicit)
                                .build());
        NatsProcessConsumer bound = NatsProcessConsumer.create(
                startOrders(s).filterSubject(null).bind(true).build(),
                PLUGIN.getServers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));

        assertThatThrownBy(bound::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("consumed again");
    }
}
