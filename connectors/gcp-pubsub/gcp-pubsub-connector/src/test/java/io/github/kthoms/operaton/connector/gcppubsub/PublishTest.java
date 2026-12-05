/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.pubsub.v1.PubsubMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The outbound side against the Pub/Sub emulator. */
class PublishTest {

    static final GcpPubSubConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish.bpmn")
    void connectorPublishesAfterCommitWithAttributesAndOrderingKey() {
        String topic = EmulatorSupport.createTopic("orders");
        String subscription = EmulatorSupport.createSubscription(topic, "orders-sub", true);

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pubsub-publish",
                        "order-9",
                        Variables.putValue("topic", topic)
                                .putValue("payload", Map.of("status", "confirmed"))
                                .putValue("attributes", Map.of("status", "confirmed", "amount", 12))
                                .putValue("orderingKey", "customer-1"));

        PubsubMessage message =
                EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20)).get(0);
        assertThat(message.getData().toStringUtf8()).isEqualTo("{\"status\":\"confirmed\"}");
        assertThat(message.getOrderingKey()).isEqualTo("customer-1");
        assertThat(message.getAttributesMap())
                .containsEntry("status", "confirmed")
                .containsEntry("amount", "12")
                .containsEntry("operaton-business-key", "order-9")
                .containsEntry("operaton-activity-id", "send")
                .containsKeys("operaton-process-instance-id", "operaton-process-definition-id");
        assertThat(message.getMessageId()).isNotBlank();
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-then-fail.bpmn")
    void nothingIsPublishedWhenTheTransactionRollsBack() {
        String topic = EmulatorSupport.createTopic("rollback");
        String subscription = EmulatorSupport.createSubscription(topic, "rollback-sub", false);
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish-then-fail",
                        Variables.putValue("topic", topic).putValue("payload", "never")))
                .hasMessageContaining("boom");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                .isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-immediate.bpmn")
    void immediateModeReturnsTheMessageIdOfTheMessageThatWasPublished() {
        String topic = EmulatorSupport.createTopic("immediate");
        String subscription = EmulatorSupport.createSubscription(topic, "immediate-sub", false);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pubsub-publish-immediate",
                        Variables.putValue("topic", topic).putValue("payload", "now"));

        Object id = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("sentId")
                .singleResult()
                .getValue();
        PubsubMessage message =
                EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20)).get(0);
        assertThat(message.getData().toStringUtf8()).isEqualTo("now");
        assertThat(id).isEqualTo(message.getMessageId());
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-class-delegate.bpmn")
    void delegateByClassNameFindsTheConnectionsThroughTheEngineAndWritesTheMessageId() {
        String topic = EmulatorSupport.createTopic("delegate");
        String subscription = EmulatorSupport.createSubscription(topic, "delegate-sub", true);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pubsub-publish-class-delegate",
                        Variables.putValue("topic", "projects/" + EmulatorSupport.PROJECT + "/topics/" + topic)
                                .putValue("payload", "hello")
                                .putValue("orderingKey", "k"));

        Object id = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("pubsubMessageId")
                .singleResult()
                .getValue();
        List<PubsubMessage> messages = EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20));
        assertThat(messages).singleElement().satisfies(message -> {
            assertThat(message.getMessageId()).isEqualTo(id);
            assertThat(message.getOrderingKey()).isEqualTo("k");
        });
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish.bpmn")
    void invalidParametersFailTheProcessStepBeforeAnythingIsPublished() {
        String topic = EmulatorSupport.createTopic("invalid");
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish",
                        Variables.putValue("topic", topic)
                                .putValue("payload", "x")
                                .putValue("attributes", Map.of("googClient", "no"))))
                .hasMessageContaining("goog");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish", Variables.putValue("topic", "a/b").putValue("payload", "x")))
                .hasMessageContaining("name is not valid");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }
}
