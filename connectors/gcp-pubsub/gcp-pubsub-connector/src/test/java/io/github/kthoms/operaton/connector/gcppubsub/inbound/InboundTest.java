/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.google.pubsub.v1.PubsubMessage;
import io.github.kthoms.operaton.connector.gcppubsub.EmulatorSupport;
import io.github.kthoms.operaton.connector.gcppubsub.EngineSupport;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubConnectorPlugin;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The inbound side against an embedded engine and the Pub/Sub emulator. */
class InboundTest {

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
        return start(subscription, engine.getRuntimeService());
    }

    private PubSubProcessConsumer start(InboundSubscription subscription, RuntimeService runtime) {
        consumer = PubSubProcessConsumer.create(
                subscription,
                PLUGIN.getRegistry().connection("gcp"),
                runtime,
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        consumer.start();
        return consumer;
    }

    private static InboundSubscription.Builder startOrders(String subscription) {
        return InboundSubscription.builder("orders")
                .subscription(subscription)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("customer", "$.customer.name?")
                .variable("tenant", "attribute:tenant?")
                .variable("messageId", "messageId")
                .variable("orderingKey", "orderingKey?");
    }

    private static long instances(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageStartsAProcessWithMappedValuesAndIsAcknowledgedAfterwards() {
        String topic = EmulatorSupport.createTopic("start");
        String subscription = EmulatorSupport.createSubscription(topic, "start-sub", true);
        start(startOrders(subscription).build());

        EmulatorSupport.publish(
                topic,
                "{\"orderId\":\"o-1\",\"amount\":99,\"customer\":{\"name\":\"Ada\"}}",
                Map.of("tenant", "acme"),
                "customer-1");

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("o-1") == 1);
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                .containsEntry("amount", 99L)
                .containsEntry("customer", "Ada")
                .containsEntry("tenant", "acme")
                .containsEntry("orderingKey", "customer-1")
                .containsKey("messageId");
        assertThat(consumer.isRunning()).isTrue();
        assertThat(consumer.failures()).isEmpty();

        consumer.close();
        assertThat(consumer.isRunning()).isFalse();
        // acknowledged: nothing is left to deliver
        assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                .isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void messageCorrelatesByBusinessKeyAndVariable() {
        String topic = EmulatorSupport.createTopic("correlate");
        String subscription = EmulatorSupport.createSubscription(topic, "correlate-sub", false);
        RuntimeService runtime = engine.getRuntimeService();
        ProcessInstance target =
                runtime.startProcessInstanceByKey("wait-message", "pay-1", Variables.putValue("orderId", "A-9"));
        ProcessInstance other =
                runtime.startProcessInstanceByKey("wait-message", "pay-1", Variables.putValue("orderId", "B-9"));
        start(InboundSubscription.builder("correlate")
                .subscription(subscription)
                .correlateMessage("payment-received")
                .businessKey("$.pay")
                .correlationKey("orderId", "$.orderId")
                .variable("paidAmount", "$.amount")
                .build());

        EmulatorSupport.publish(topic, "{\"pay\":\"pay-1\",\"orderId\":\"A-9\",\"amount\":5}");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(runtime.createProcessInstanceQuery()
                                .processInstanceId(target.getId())
                                .count())
                        .isZero());
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(other.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = {"bpmn/wait-message.bpmn"})
    void aFailedEngineCallIsNackedAndTheMessageIsRedeliveredUntilItSucceeds() throws Exception {
        String topic = EmulatorSupport.createTopic("redeliver");
        String subscription = EmulatorSupport.createSubscription(topic, "redeliver-sub", false);
        RuntimeService runtime = engine.getRuntimeService();
        start(InboundSubscription.builder("redeliver")
                .subscription(subscription)
                .correlateMessage("payment-received")
                .businessKey("$.pay")
                .build());

        // no process waits for the message yet: the correlation fails in the engine, the message is nacked
        EmulatorSupport.publish(topic, "{\"pay\":\"late-1\"}");
        Thread.sleep(3000);
        ProcessInstance target = runtime.startProcessInstanceByKey("wait-message", "late-1");

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(runtime.createProcessInstanceQuery()
                                .processInstanceId(target.getId())
                                .count())
                        .isZero());
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonMessageIsDroppedAcknowledgedAndLogged() {
        String topic = EmulatorSupport.createTopic("poison-drop");
        String subscription = EmulatorSupport.createSubscription(topic, "poison-drop-sub", false);
        start(startOrders(subscription).build());

        EmulatorSupport.publish(topic, "this is not json");
        EmulatorSupport.publish(topic, "{\"orderId\":\"ok-1\",\"amount\":1}");

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("ok-1") == 1);
        consumer.close();
        assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                .isTrue();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void poisonMessageGoesToTheDeadLetterTopicWithTheReason() {
        String topic = EmulatorSupport.createTopic("poison-dlq");
        String subscription = EmulatorSupport.createSubscription(topic, "poison-dlq-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("dlq");
        String dlqSubscription = EmulatorSupport.createSubscription(dlqTopic, "dlq-sub", false);
        start(startOrders(subscription).deadLetterTopic(dlqTopic).build());

        EmulatorSupport.publish(topic, "{\"no-order-id\":true}", Map.of("kept", "yes"), null);

        PubsubMessage dead =
                EmulatorSupport.pull(dlqSubscription, 1, Duration.ofSeconds(30)).get(0);
        assertThat(dead.getData().toStringUtf8()).isEqualTo("{\"no-order-id\":true}");
        assertThat(dead.getAttributesMap())
                .containsEntry("kept", "yes")
                .containsEntry(
                        PubSubProcessConsumer.DLQ_SUBSCRIPTION, "projects/test-project/subscriptions/" + subscription)
                .containsKey(PubSubProcessConsumer.DLQ_MESSAGE_ID);
        assertThat(dead.getAttributesMap().get(PubSubProcessConsumer.DLQ_REASON))
                .contains("source '$.orderId'")
                .doesNotContain("no-order-id");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void nackPoisonHandlingLeavesTheMessageOnTheSubscription() {
        String topic = EmulatorSupport.createTopic("poison-nack");
        String subscription = EmulatorSupport.createSubscription(topic, "poison-nack-sub", false);
        start(startOrders(subscription).onPoison(PoisonHandling.NACK).build());

        EmulatorSupport.publish(topic, "not json");
        // give the consumer time to receive and nack it, then stop it: the message must still be there
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).until(() -> true);
        consumer.close();

        List<PubsubMessage> left = EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20));
        assertThat(left)
                .singleElement()
                .satisfies(m -> assertThat(m.getData().toStringUtf8()).isEqualTo("not json"));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messagesWithTheSameOrderingKeyAreHandledInPublishOrderEvenWithSeveralHandlerThreads() {
        String topic = EmulatorSupport.createTopic("ordered");
        String subscription = EmulatorSupport.createSubscription(topic, "ordered-sub", true);
        List<String> handled = Collections.synchronizedList(new ArrayList<>());
        RuntimeService recording = recording(engine.getRuntimeService(), handled);
        start(
                InboundSubscription.builder("ordered")
                        .subscription(subscription)
                        .startProcess("wait-task")
                        .businessKey("$.n")
                        .concurrency(4)
                        .build(),
                recording);

        List<String> bodies = IntStream.range(0, 25)
                .mapToObj(i -> "{\"n\":\"" + String.format("%02d", i) + "\"}")
                .toList();
        EmulatorSupport.publishInOrder(topic, bodies, "one-key");

        await().atMost(Duration.ofSeconds(60)).until(() -> handled.size() == 25);
        assertThat(handled)
                .containsExactlyElementsOf(IntStream.range(0, 25)
                        .mapToObj(i -> String.format("%02d", i))
                        .toList());
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void anOptionalBusinessKeyThatIsMissingIsPoisonAndNeverStartsAnInstanceWithoutKey() {
        String topic = EmulatorSupport.createTopic("nokey");
        String subscription = EmulatorSupport.createSubscription(topic, "nokey-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("nokey-dlq");
        String dlqSubscription = EmulatorSupport.createSubscription(dlqTopic, "nokey-dlq-sub", false);
        start(InboundSubscription.builder("nokey")
                .subscription(subscription)
                .startProcess("wait-task")
                .businessKey("$.orderId?")
                .deadLetterTopic(dlqTopic)
                .build());

        EmulatorSupport.publish(topic, "{\"amount\":1}");

        assertThat(EmulatorSupport.pull(dlqSubscription, 1, Duration.ofSeconds(30)))
                .hasSize(1);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void theDeadLetterTopicMustNotBeTheTopicOfTheConsumedSubscription() {
        String topic = EmulatorSupport.createTopic("loop");
        String subscription = EmulatorSupport.createSubscription(topic, "loop-sub", false);
        PubSubProcessConsumer looping = PubSubProcessConsumer.create(
                InboundSubscription.builder("loop")
                        .subscription(subscription)
                        .startProcess("wait-task")
                        .deadLetterTopic(topic)
                        .build(),
                PLUGIN.getRegistry().connection("gcp"),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(5));

        assertThatThrownBy(looping::start)
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("dead-letter topic")
                .hasMessageContaining("attached to");
    }

    @Test
    void startFailsLoudlyForAMissingSubscriptionAndForAMissingDeadLetterTopic() {
        String topic = EmulatorSupport.createTopic("exists");
        String subscription = EmulatorSupport.createSubscription(topic, "exists-sub", false);
        PubSubProcessConsumer missing = PubSubProcessConsumer.create(
                InboundSubscription.builder("missing")
                        .subscription("no-such-subscription")
                        .startProcess("wait-task")
                        .build(),
                PLUGIN.getRegistry().connection("gcp"),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(5));
        assertThatThrownBy(missing::start)
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("no-such-subscription")
                .hasMessageContaining("does not exist");

        PubSubProcessConsumer noDeadLetter = PubSubProcessConsumer.create(
                InboundSubscription.builder("nodlq")
                        .subscription(subscription)
                        .startProcess("wait-task")
                        .deadLetterTopic("no-such-topic")
                        .build(),
                PLUGIN.getRegistry().connection("gcp"),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(5));
        assertThatThrownBy(noDeadLetter::start)
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("no-such-topic")
                .hasMessageContaining("does not exist");
    }

    /** A runtime service that records the business key of every process start, in call order. */
    private static RuntimeService recording(RuntimeService delegate, List<String> businessKeys) {
        return (RuntimeService) Proxy.newProxyInstance(
                RuntimeService.class.getClassLoader(), new Class<?>[] {RuntimeService.class}, (proxy, method, args) -> {
                    Object result = invoke(delegate, method, args);
                    if (method.getName().equals("createProcessInstanceByKey")) {
                        ProcessInstantiationBuilder builder = (ProcessInstantiationBuilder) result;
                        return Proxy.newProxyInstance(
                                ProcessInstantiationBuilder.class.getClassLoader(),
                                new Class<?>[] {ProcessInstantiationBuilder.class},
                                (p, m, a) -> {
                                    if (m.getName().equals("execute")) {
                                        // the engine call happens here; record before it, in handler order
                                        businessKeys.add(String.valueOf(lastBusinessKey.get()));
                                    }
                                    if (m.getName().equals("businessKey")) {
                                        lastBusinessKey.set((String) a[0]);
                                    }
                                    Object inner = invoke(builder, m, a);
                                    return inner == builder ? p : inner;
                                });
                    }
                    return result;
                });
    }

    private static final ThreadLocal<String> lastBusinessKey = new ThreadLocal<>();

    private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
