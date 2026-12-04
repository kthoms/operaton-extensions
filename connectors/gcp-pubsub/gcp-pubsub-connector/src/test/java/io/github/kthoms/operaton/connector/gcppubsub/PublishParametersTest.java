/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.pubsub.v1.PubsubMessage;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/** Parameter handling of {@code pubsub-publish} and the delegate, on an embedded engine and the Pub/Sub emulator. */
class PublishParametersTest {

    static final GcpPubSubConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static VariableMap vars(String topic, Object payload) {
        return Variables.putValue("topic", topic).putValue("payload", payload);
    }

    private static PubsubMessage single(String subscription) {
        return EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20)).get(0);
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-options.bpmn")
    void anExplicitAttributeWinsOverAProcessAttributeOfTheSameName() {
        String topic = EmulatorSupport.createTopic("clash");
        String subscription = EmulatorSupport.createSubscription(topic, "clash-sub", false);

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pubsub-publish-options",
                        "bk-1",
                        vars(topic, "x").putValue("attributes", Map.of("operaton-business-key", "override")));

        assertThat(single(subscription).getAttributesMap())
                .containsEntry("operaton-business-key", "override")
                .containsEntry("operaton-activity-id", "send");
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-options.bpmn")
    void processAttributesFalseSendsOnlyTheExplicitAttributes() {
        String topic = EmulatorSupport.createTopic("noproc");
        String subscription = EmulatorSupport.createSubscription(topic, "noproc-sub", false);

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pubsub-publish-options",
                        "bk-2",
                        vars(topic, "x")
                                .putValue("attributes", Map.of("a", "b"))
                                .putValue("processAttributes", false));

        assertThat(single(subscription).getAttributesMap()).containsOnly(Map.entry("a", "b"));
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-options.bpmn")
    void processAttributesGivenAsTextFalseIsHonouredAndGarbageFailsTheStep() {
        String topic = EmulatorSupport.createTopic("textbool");
        String subscription = EmulatorSupport.createSubscription(topic, "textbool-sub", false);
        RuntimeService runtime = engine.getRuntimeService();

        runtime.startProcessInstanceByKey(
                "pubsub-publish-options", vars(topic, "x").putValue("processAttributes", "FALSE"));
        assertThat(single(subscription).getAttributesMap()).isEmpty();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish-options", vars(topic, "x").putValue("processAttributes", "maybe")))
                .hasMessageContaining("must be true or false");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-options.bpmn")
    void malformedParametersFailTheStepAndPublishNothing() {
        String topic = EmulatorSupport.createTopic("malformed");
        String subscription = EmulatorSupport.createSubscription(topic, "malformed-sub", false);
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish-options", vars(topic, "x").putValue("deliveryMode", "SOON")))
                .hasMessageContaining("must be one of");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("pubsub-publish-options", vars(topic, "")))
                .hasMessageContaining("'message' is required");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("pubsub-publish-options", vars(topic, null)))
                .hasMessageContaining("'message' is required");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish-options", vars(topic, "x").putValue("attributes", "not-a-map")))
                .hasMessageContaining("must be a map");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish-options", vars(topic, "x").putValue("attributes", Map.of(" ", "v"))))
                .hasMessageContaining("attribute names must not be blank");
        Map<String, Object> nullValue = new HashMap<>();
        nullValue.put("k", null);
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish-options", vars(topic, "x").putValue("attributes", nullValue)))
                .hasMessageContaining("has no value");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "pubsub-publish-options", vars(topic, "x").putValue("connection", "nope")))
                .hasMessageContaining("Unknown Google Cloud connection 'nope'");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                .isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-unknown-parameter.bpmn")
    void theConnectorRejectsAnUnknownParameter() {
        String topic = EmulatorSupport.createTopic("unknown");
        String subscription = EmulatorSupport.createSubscription(topic, "unknown-sub", false);
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(
                        () -> runtime.startProcessInstanceByKey("pubsub-publish-unknown-parameter", vars(topic, "x")))
                .hasMessageContaining("Unknown parameter 'bogus'");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                .isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-delegate-options.bpmn")
    void theDelegateIgnoresOtherLocalVariablesAndUsesTheResultPrefix() {
        String topic = EmulatorSupport.createTopic("prefix");
        String subscription = EmulatorSupport.createSubscription(topic, "prefix-sub", false);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pubsub-publish-delegate-options", vars(topic, "hi").putValue("prefix", "order"));

        PubsubMessage message = single(subscription);
        Object id = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("orderMessageId")
                .singleResult()
                .getValue();
        assertThat(id).isEqualTo(message.getMessageId());
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("pubsubMessageId")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish-delegate-options.bpmn")
    void aBlankResultPrefixFallsBackToTheDefault() {
        String topic = EmulatorSupport.createTopic("blankprefix");
        EmulatorSupport.createSubscription(topic, "blankprefix-sub", false);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pubsub-publish-delegate-options", vars(topic, "hi").putValue("prefix", " "));

        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("pubsubMessageId")
                        .count())
                .isEqualTo(1);
    }
}
