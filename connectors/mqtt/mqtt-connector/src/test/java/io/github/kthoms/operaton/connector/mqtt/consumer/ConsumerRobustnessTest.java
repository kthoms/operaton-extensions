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
package io.github.kthoms.operaton.connector.mqtt.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import io.github.kthoms.operaton.connector.mqtt.BlockingDelegate;
import io.github.kthoms.operaton.connector.mqtt.EngineSupport;
import io.github.kthoms.operaton.connector.mqtt.LongMessageFailingDelegate;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.ThreadProbe;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBroker;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttSession;
import io.github.kthoms.operaton.connector.mqtt.broker.ReceivedMessage;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.LoggerFactory;

/** Back-pressure, the worker's failure boundary, the business key of a correlation and the dead-letter reason. */
class ConsumerRobustnessTest {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private final List<MqttProcessConsumer> consumers = new ArrayList<>();

    @AfterEach
    void stop() {
        BlockingDelegate.open();
        consumers.forEach(MqttProcessConsumer::close);
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private MqttProcessConsumer start(MqttSubscription subscription) {
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("main"), engine.getRuntimeService(), Duration.ofSeconds(10));
        consumer.start();
        consumers.add(consumer);
        return consumer;
    }

    @Test
    @org.junit.jupiter.api.Timeout(120)
    @Deployment(resources = "bpmn/block-on-start.bpmn")
    void aFullPrefetchQueueDoesNotStallThePublishesOfTheSameBroker() {
        BlockingDelegate.reset();
        String topic = MosquittoBroker.unique("full");
        String out = MosquittoBroker.unique("out");
        start(MqttSubscription.builder("full")
                .topicFilter(topic)
                .startProcess("block-on-start")
                .prefetch(1)
                .build());

        // the first message blocks in the engine, the second fills the queue, the third waits for room
        for (int i = 0; i < 6; i++) {
            MosquittoBroker.publish(topic, "{\"n\":" + i + "}");
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> BlockingDelegate.entered() >= 1);
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !ThreadProbe.waitingForRoom().isEmpty());

        // the thread that waits is this subscription's own, not a thread of the client library's shared scheduler
        assertThat(ThreadProbe.waitingForRoom())
                .allSatisfy(name -> assertThat(name).startsWith("mqtt-callback-"));

        // meanwhile the engine publishes on the same broker: every acknowledgement arrives
        try (Collector collector = MosquittoBroker.collect(out)) {
            var publisher = PLUGIN.getBrokers().get("main").publisher();
            for (int i = 0; i < 400; i++) {
                publisher.publishNow(OutboundMessage.builder(out).text("m" + i).build());
            }
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> collector.messages().size() == 400);
        }

        // nothing was lost: once the engine is free every message is processed, in order
        BlockingDelegate.open();
        await().atMost(Duration.ofSeconds(20)).until(() -> BlockingDelegate.entered() == 6);
        await().atMost(Duration.ofSeconds(10))
                .until(() ->
                        engine.getRuntimeService().createProcessInstanceQuery().count() == 6);
    }

    @Test
    @org.junit.jupiter.api.Timeout(120)
    @Deployment(resources = "bpmn/block-on-start.bpmn")
    void aMessageOfAnOldConnectionIsNeverProcessedUnderTheNewConnectionsEpoch() {
        BlockingDelegate.reset();
        String topic = MosquittoBroker.unique("epoch");
        MqttBroker broker = PLUGIN.getBrokers().get("main");
        java.util.concurrent.atomic.AtomicReference<MqttSession> session =
                new java.util.concurrent.atomic.AtomicReference<>();
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                MqttSubscription.builder("epoch")
                        .topicFilter(topic)
                        .startProcess("block-on-start")
                        .businessKey("$.n")
                        .prefetch(1)
                        .build(),
                broker,
                engine.getRuntimeService(),
                Duration.ofSeconds(10),
                (id, sink) -> {
                    session.set(broker.openSession(id, sink));
                    return session.get();
                });
        consumer.start();
        consumers.add(consumer);

        // message 1 blocks in the engine, 2 waits in the queue, 3 waits for room (the callback thread), 4 and 5 wait
        // behind it in the callback queue: all of them arrived on the first connection
        for (int i = 1; i <= 5; i++) {
            MosquittoBroker.publish(topic, "{\"n\":\"" + i + "\"}");
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> BlockingDelegate.entered() >= 1);
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !ThreadProbe.waitingForRoom().isEmpty());

        // the connection goes away (the broker keeps the session), then the engine is free: the worker reconnects while
        // the callback thread is still parked, and only then do messages 4 and 5 reach the callback
        session.get().disconnect();
        BlockingDelegate.open();

        await().atMost(Duration.ofSeconds(20)).until(() -> consumer.connections() >= 2);
        for (int key = 2; key <= 5; key++) {
            String businessKey = String.valueOf(key);
            await().atMost(Duration.ofSeconds(20)).until(() -> count(businessKey) >= 1);
        }
        // settle: redeliveries have all been processed
        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).until(() -> true);
        for (int key = 2; key <= 5; key++) {
            assertThat(count(String.valueOf(key)))
                    .as(
                            "engine calls for message %d (message 1 may repeat: its acknowledgement died with the connection)",
                            key)
                    .isEqualTo(1);
        }
    }

    private static long count(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    /** A session that fails like a bug would: an unchecked exception from the worker's own call. */
    private static final class FailingSession implements MqttSession {
        private final MqttSession delegate;
        private final AtomicBoolean armed;

        FailingSession(MqttSession delegate, AtomicBoolean armed) {
            this.delegate = delegate;
            this.armed = armed;
        }

        @Override
        public void connect(boolean cleanStart) {
            delegate.connect(cleanStart);
        }

        @Override
        public void subscribe(String topicFilter, QosLevel qos) {
            delegate.subscribe(topicFilter, qos);
        }

        @Override
        public boolean isConnected() {
            return delegate.isConnected();
        }

        @Override
        public long epoch() {
            if (armed.get()) {
                throw new IllegalStateException("injected failure in the worker");
            }
            return delegate.epoch();
        }

        @Override
        public void publish(OutboundMessage message) {
            delegate.publish(message);
        }

        @Override
        public void disconnect() {
            delegate.disconnect();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void anUnexpectedExceptionInTheWorkerIsRecordedLoggedAndStopsTheConsumerExplicitly() {
        Logger logger = (Logger) LoggerFactory.getLogger(MqttProcessConsumer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String topic = MosquittoBroker.unique("bug");
            AtomicBoolean armed = new AtomicBoolean();
            MqttSubscription subscription = MqttSubscription.builder("bug")
                    .topicFilter(topic)
                    .startProcess("wait-task")
                    .businessKey("$.n")
                    .build();
            MqttBroker broker = PLUGIN.getBrokers().get("main");
            java.util.function.BiFunction<String, Consumer<ReceivedMessage>, MqttSession> sessions =
                    (id, sink) -> new FailingSession(broker.openSession(id, sink), armed);
            MqttProcessConsumer consumer = MqttProcessConsumer.create(
                    subscription, broker, engine.getRuntimeService(), Duration.ofSeconds(5), sessions);
            consumer.start();
            consumers.add(consumer);
            armed.set(true);

            MosquittoBroker.publish(topic, "{\"n\":\"1\"}");

            await().atMost(Duration.ofSeconds(10))
                    .until(() -> !consumer.failures().isEmpty());
            assertThat(consumer.failures().get(0))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("injected failure in the worker");
            await().atMost(Duration.ofSeconds(5)).until(() -> !consumer.isRunning());
            assertThat(appender.list).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getFormattedMessage()).contains("'bug'").contains("unexpected error");
                assertThat(event.getThrowableProxy().getMessage()).isEqualTo("injected failure in the worker");
            });
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void aMissingOptionalBusinessKeyDeadLettersTheMessageInsteadOfCorrelatingAnyWaitingInstance() {
        String topic = MosquittoBroker.unique("nokey");
        String dlt = MosquittoBroker.unique("nokey-dlt");
        ProcessInstance other = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "device-a", Variables.createVariables());
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            // the key is optional in the mapping, but a correlation without it would hit the one waiting instance
            start(MqttSubscription.builder("nokey")
                    .topicFilter(topic)
                    .correlateMessage("payment-received")
                    .businessKey("$.orderId?")
                    .deadLetterTopic(dlt)
                    .build());

            MosquittoBroker.publish(topic, "{\"amount\":12}");

            await().atMost(Duration.ofSeconds(10)).until(() -> dead.messages().size() == 1);
            Mqtt5Publish message = dead.messages().get(0);
            assertThat(Collector.property(message, MqttProcessConsumer.DLT_REASON))
                    .contains("business key");
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceId(other.getId())
                            .active()
                            .count())
                    .as("the other device's instance was not correlated")
                    .isEqualTo(1);

            // with the key present the correlation works
            MosquittoBroker.publish(topic, "{\"orderId\":\"device-a\"}");
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .processInstanceId(other.getId())
                                    .count()
                            == 0);
        }
    }

    @Test
    @Deployment(resources = "bpmn/fail-long.bpmn")
    void theDeadLetterReasonIsCappedAndCarriesNoMoreThanTheStartOfTheEngineMessage() {
        String topic = MosquittoBroker.unique("reason");
        String dlt = MosquittoBroker.unique("reason-dlt");
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            start(MqttSubscription.builder("reason")
                    .topicFilter(topic)
                    .startProcess("fail-long")
                    .maxAttempts(1)
                    .deadLetterTopic(dlt)
                    .build());

            MosquittoBroker.publish(topic, "{\"n\":1}");

            await().atMost(Duration.ofSeconds(10)).until(() -> dead.messages().size() == 1);
            String reason = Collector.property(dead.messages().get(0), MqttProcessConsumer.DLT_REASON);
            assertThat(reason.length()).isLessThanOrEqualTo(MqttProcessConsumer.MAX_REASON_LENGTH);
            assertThat(reason).contains("the engine call failed 1 times").contains("IllegalStateException");
            assertThat(reason).doesNotContain(LongMessageFailingDelegate.SECRET).doesNotContain("x".repeat(200));
        }
    }

    @Test
    void truncateKeepsTheLimitAndNeverSplitsASurrogatePair() {
        assertThat(MqttProcessConsumer.truncate("short", 10)).isEqualTo("short");
        String cut = MqttProcessConsumer.truncate("x".repeat(5000), 1024);
        assertThat(cut).hasSize(1024).endsWith("...");
        // 1021 characters then a surrogate pair straddling the cut
        String emoji = "x".repeat(1020) + "😀" + "y".repeat(100);
        String safe = MqttProcessConsumer.truncate(emoji, 1024);
        assertThat(safe.length()).isLessThanOrEqualTo(1024);
        String beforeMarker = safe.substring(0, safe.length() - 3);
        assertThat(Character.isHighSurrogate(beforeMarker.charAt(beforeMarker.length() - 1)))
                .isFalse();
    }
}
