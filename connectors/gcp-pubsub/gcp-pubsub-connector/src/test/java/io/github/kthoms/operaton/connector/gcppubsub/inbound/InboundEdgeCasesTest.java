/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.google.api.gax.core.NoCredentialsProvider;
import com.google.api.gax.grpc.GrpcTransportChannel;
import com.google.api.gax.rpc.FixedTransportChannelProvider;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.protobuf.ByteString;
import com.google.pubsub.v1.PubsubMessage;
import com.google.pubsub.v1.TopicName;
import io.github.kthoms.operaton.connector.gcppubsub.EmulatorSupport;
import io.github.kthoms.operaton.connector.gcppubsub.EngineSupport;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubConnectorPlugin;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** Edge cases of the consumer: text bodies, binary data, missing correlation keys, lifecycle misuse. */
class InboundEdgeCasesTest {

    static final GcpPubSubConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private PubSubProcessConsumer consumer;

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

    private PubSubProcessConsumer start(InboundSubscription subscription) {
        consumer = PubSubProcessConsumer.create(
                subscription,
                PLUGIN.getRegistry().connection("gcp"),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        consumer.start();
        return consumer;
    }

    private static void publishBytes(String topic, byte[] data) throws Exception {
        ManagedChannel channel = ManagedChannelBuilder.forTarget(EmulatorSupport.endpoint())
                .usePlaintext()
                .build();
        Publisher publisher = Publisher.newBuilder(TopicName.of(EmulatorSupport.PROJECT, topic))
                .setChannelProvider(FixedTransportChannelProvider.create(GrpcTransportChannel.create(channel)))
                .setCredentialsProvider(NoCredentialsProvider.create())
                .build();
        try {
            publisher
                    .publish(PubsubMessage.newBuilder()
                            .setData(ByteString.copyFrom(data))
                            .build())
                    .get(10, TimeUnit.SECONDS);
        } finally {
            publisher.shutdown();
            publisher.awaitTermination(10, TimeUnit.SECONDS);
            channel.shutdownNow();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aTextBodyStartsAProcessWithTheWholeTextAndNoJsonParsing() {
        String topic = EmulatorSupport.createTopic("text");
        String subscription = EmulatorSupport.createSubscription(topic, "text-sub", false);
        start(InboundSubscription.builder("text")
                .subscription(subscription)
                .startProcess("wait-task")
                .bodyFormat(BodyFormat.TEXT)
                .businessKey("attribute:key")
                .build());

        EmulatorSupport.publish(topic, "not json {at all", java.util.Map.of("key", "t-1"), null);

        await().atMost(Duration.ofSeconds(30))
                .until(() -> engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("t-1")
                                .count()
                        == 1);
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("t-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "payload"))
                .isEqualTo("not json {at all");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void dataThatIsNotUtf8IsPoisonAndReachesTheDeadLetterTopicByteForByte() throws Exception {
        String topic = EmulatorSupport.createTopic("binary");
        String subscription = EmulatorSupport.createSubscription(topic, "binary-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("binary-dlq");
        String dlqSubscription = EmulatorSupport.createSubscription(dlqTopic, "binary-dlq-sub", false);
        start(InboundSubscription.builder("binary")
                .subscription(subscription)
                .startProcess("wait-task")
                .bodyFormat(BodyFormat.TEXT)
                .deadLetterTopic(dlqTopic)
                .build());
        byte[] invalid = {(byte) 0xC3, (byte) 0x28, (byte) 0xFF, 0x00, 0x41};

        publishBytes(topic, invalid);

        List<PubsubMessage> letters = EmulatorSupport.pull(dlqSubscription, 1, Duration.ofSeconds(30));
        assertThat(letters).singleElement().satisfies(letter -> {
            assertThat(letter.getData().toByteArray()).isEqualTo(invalid);
            assertThat(letter.getAttributesMap().get(PubSubProcessConsumer.DLQ_REASON))
                    .contains("not valid UTF-8");
        });
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void aMissingCorrelationKeyIsPoisonAndNeverCorrelatesWithoutIt() {
        String topic = EmulatorSupport.createTopic("nokey");
        String subscription = EmulatorSupport.createSubscription(topic, "nokey-sub", false);
        RuntimeService runtime = engine.getRuntimeService();
        ProcessInstance waiting =
                runtime.startProcessInstanceByKey("wait-message", "k-1", Variables.putValue("orderId", "A-1"));
        start(InboundSubscription.builder("nokey")
                .subscription(subscription)
                .correlateMessage("payment-received")
                .correlationKey("orderId", "$.orderId?")
                .build());

        EmulatorSupport.publish(topic, "{\"other\":1}");

        // acknowledged as poison (dropped): nothing is left to deliver, and the waiting instance was not touched
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(2)))
                        .isTrue());
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void lifecycleMisuseFailsLoudly() {
        String topic = EmulatorSupport.createTopic("lifecycle");
        String subscription = EmulatorSupport.createSubscription(topic, "lifecycle-sub", false);
        PubSubProcessConsumer started = start(InboundSubscription.builder("lifecycle")
                .subscription(subscription)
                .startProcess("wait-task")
                .build());

        assertThatThrownBy(started::start).isInstanceOf(IllegalStateException.class);
        started.close();
        started.close();
        assertThat(started.isRunning()).isFalse();
        assertThatThrownBy(started::start).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aPoisonMessageWithManyAttributesStillReachesTheDeadLetterTopic() {
        String topic = EmulatorSupport.createTopic("manyattrs");
        String subscription = EmulatorSupport.createSubscription(topic, "manyattrs-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("manyattrs-dlq");
        String dlqSubscription = EmulatorSupport.createSubscription(dlqTopic, "manyattrs-dlq-sub", false);
        start(InboundSubscription.builder("manyattrs")
                .subscription(subscription)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .deadLetterTopic(dlqTopic)
                .build());
        java.util.Map<String, String> attributes = new java.util.HashMap<>();
        for (int i = 0; i < 99; i++) {
            attributes.put("a" + i, "v");
        }

        EmulatorSupport.publish(topic, "not json", attributes, null);

        // the poison message must be dead-lettered and acknowledged, not redelivered forever
        List<PubsubMessage> letters = EmulatorSupport.pull(dlqSubscription, 1, Duration.ofSeconds(20));
        assertThat(letters).hasSize(1);
        consumer.close();
        assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                .isTrue();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {97, 98, 100})
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonMessagesAtTheAttributeLimitReachTheDeadLetterTopicWithinTheLimits(int count) {
        String topic = EmulatorSupport.createTopic("limit" + count);
        String subscription = EmulatorSupport.createSubscription(topic, "limit-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("limit-dlq");
        String dlqSubscription = EmulatorSupport.createSubscription(dlqTopic, "limit-dlq-sub", false);
        start(InboundSubscription.builder("limit")
                .subscription(subscription)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .deadLetterTopic(dlqTopic)
                .build());
        java.util.Map<String, String> attributes = new java.util.HashMap<>();
        for (int i = 0; i < count; i++) {
            attributes.put("a" + i, "v");
        }

        EmulatorSupport.publish(topic, "not json", attributes, null);

        List<PubsubMessage> letters = EmulatorSupport.pull(dlqSubscription, 1, Duration.ofSeconds(20));
        assertThat(letters).hasSize(1);
        assertThat(letters.get(0).getAttributesCount()).isLessThanOrEqualTo(100);
        assertThat(letters.get(0).getAttributesMap().containsKey("x-dlq-truncated"))
                .isEqualTo(count > 97);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aPoisonMessageWithA1024ByteAttributeValueIsDeadLetteredUnchanged() {
        String topic = EmulatorSupport.createTopic("bytes");
        String subscription = EmulatorSupport.createSubscription(topic, "bytes-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("bytes-dlq");
        String dlqSubscription = EmulatorSupport.createSubscription(dlqTopic, "bytes-dlq-sub", false);
        start(InboundSubscription.builder("bytes")
                .subscription(subscription)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .deadLetterTopic(dlqTopic)
                .build());
        String value = "é".repeat(512);

        EmulatorSupport.publish(topic, "not json", java.util.Map.of("big", value), null);

        List<PubsubMessage> letters = EmulatorSupport.pull(dlqSubscription, 1, Duration.ofSeconds(20));
        assertThat(letters).hasSize(1);
        assertThat(letters.get(0).getAttributesMap()).containsEntry("big", value);
    }

    /** Captures what a logger writes while a test runs. */
    private static final class Capture implements AutoCloseable {
        final ch.qos.logback.classic.Logger logger;
        final ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();

        Capture(Class<?> type) {
            logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(type);
            appender.start();
            logger.addAppender(appender);
        }

        java.util.List<ch.qos.logback.classic.spi.ILoggingEvent> events() {
            return new java.util.ArrayList<>(appender.list);
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }

    /** A nack shows as the same message arriving again: it is logged a second time with the same message id. */
    private static void assertNackedAndRedelivered(Capture capture, String marker) {
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            java.util.Map<String, Long> perMessage = new java.util.HashMap<>();
            capture.events().stream()
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .filter(text -> text.contains(marker))
                    .forEach(text -> perMessage.merge(text.replaceAll("(?s).*?message (\\d+).*", "$1"), 1L, Long::sum));
            return perMessage.values().stream().anyMatch(count -> count >= 2);
        });
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aFailedDeadLetterPublishIsNackedAndLoggedWithStatusExceptionAndReason() {
        String topic = EmulatorSupport.createTopic("dlqfail");
        String subscription = EmulatorSupport.createSubscription(topic, "dlqfail-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("dlqfail-dlq");
        try (Capture capture = new Capture(PubSubProcessConsumer.class)) {
            start(InboundSubscription.builder("dlqfail")
                    .subscription(subscription)
                    .startProcess("wait-task")
                    .businessKey("$.orderId")
                    .deadLetterTopic(dlqTopic)
                    .build());
            // the topic existed at start and is gone when the poison message arrives
            EmulatorSupport.deleteTopic(dlqTopic);

            EmulatorSupport.publish(topic, "not json");

            await().atMost(Duration.ofSeconds(30))
                    .until(() -> capture.events().stream()
                            .anyMatch(event -> event.getFormattedMessage().contains("could not be published")));
            ch.qos.logback.classic.spi.ILoggingEvent event = capture.events().stream()
                    .filter(e -> e.getFormattedMessage().contains("could not be published"))
                    .findFirst()
                    .orElseThrow();
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.ERROR);
            assertThat(event.getFormattedMessage())
                    .contains("is poison")
                    .contains(dlqTopic)
                    .contains("NOT_FOUND")
                    .contains("NotFoundException")
                    .contains("negatively acknowledged")
                    .doesNotContain("not json");
            // the stack trace is attached for the operator
            assertThat(event.getThrowableProxy()).isNotNull();
            assertNackedAndRedelivered(capture, "could not be published");
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void anEngineFailureIsLoggedWithTheExceptionClassAndStackTraceAndNacked() {
        String topic = EmulatorSupport.createTopic("enginelog");
        String subscription = EmulatorSupport.createSubscription(topic, "enginelog-sub", false);
        try (Capture capture = new Capture(PubSubProcessConsumer.class)) {
            start(InboundSubscription.builder("enginelog")
                    .subscription(subscription)
                    .correlateMessage("payment-received")
                    .businessKey("$.pay")
                    .build());

            // no process waits for the message: the correlation fails in the engine
            EmulatorSupport.publish(topic, "{\"pay\":\"nobody\"}");

            await().atMost(Duration.ofSeconds(30))
                    .until(() -> capture.events().stream()
                            .anyMatch(event -> event.getFormattedMessage().contains("failed in the engine")));
            ch.qos.logback.classic.spi.ILoggingEvent event = capture.events().stream()
                    .filter(e -> e.getFormattedMessage().contains("failed in the engine"))
                    .findFirst()
                    .orElseThrow();
            assertThat(event.getFormattedMessage()).contains("MismatchingMessageCorrelationException");
            assertThat(event.getThrowableProxy()).isNotNull();
            assertThat(event.getThrowableProxy().getClassName()).contains("MismatchingMessageCorrelationException");
            assertNackedAndRedelivered(capture, "failed in the engine");
        }
    }

    /**
     * The emulator does not take messages above 4 MB, so a copy above the 10 MB limit cannot be produced end to end:
     * the branch is driven directly on a started consumer.
     */
    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void anUncopyablePoisonMessageIsAcknowledgedAndLoggedWithTheRecoveryFields() {
        String topic = EmulatorSupport.createTopic("huge");
        String subscription = EmulatorSupport.createSubscription(topic, "huge-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("huge-dlq");
        try (Capture capture = new Capture(PubSubProcessConsumer.class)) {
            start(InboundSubscription.builder("huge")
                    .subscription(subscription)
                    .startProcess("wait-task")
                    .businessKey("$.orderId")
                    .deadLetterTopic(dlqTopic)
                    .build());
            PubsubMessage message = PubsubMessage.newBuilder()
                    .setMessageId("4711")
                    .setData(ByteString.copyFromUtf8("SECRET-PAYLOAD"))
                    .setPublishTime(com.google.protobuf.Timestamp.newBuilder().setSeconds(1_700_000_000L))
                    .build();
            java.util.concurrent.atomic.AtomicReference<String> answer =
                    new java.util.concurrent.atomic.AtomicReference<>();
            com.google.cloud.pubsub.v1.AckReplyConsumer recording = new com.google.cloud.pubsub.v1.AckReplyConsumer() {
                @Override
                public void ack() {
                    answer.set("ack");
                }

                @Override
                public void nack() {
                    answer.set("nack");
                }
            };

            consumer.acknowledgeUncopyable(
                    message,
                    new MappingException("bad", null),
                    new IllegalArgumentException("the dead-letter copy has 10000100 bytes"),
                    recording);

            assertThat(answer.get()).isEqualTo("ack");
            ch.qos.logback.classic.spi.ILoggingEvent event = capture.events().get(0);
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.ERROR);
            assertThat(event.getFormattedMessage())
                    .contains("projects/test-project/subscriptions/" + subscription)
                    .contains("message 4711")
                    .contains("published 2023-11-14T22:13:20Z")
                    .contains(dlqTopic)
                    .contains("acknowledged and lost")
                    .doesNotContain("SECRET-PAYLOAD");
            assertThat(event.getThrowableProxy()).isNotNull();
        }
    }
}
