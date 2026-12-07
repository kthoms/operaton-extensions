/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pulsar.internal.ClientSettings;
import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import io.github.kthoms.operaton.connector.pulsar.producer.ProduceAction;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.apache.pulsar.client.impl.conf.ConsumerConfigurationData;
import org.junit.jupiter.api.Test;

/** Parameter handling of the produce action and validation of pass-through properties; no broker, no engine. */
class ProduceActionTest {

    private static OutboundMessage build(Map<String, Object> parameters) {
        return ProduceAction.buildMessage(new HashMap<>(parameters), null);
    }

    @Test
    void buildsTheMessageFromTheParameters() {
        OutboundMessage message = build(Map.of(
                "topic",
                "orders",
                "key",
                42,
                "value",
                Map.of("a", 1),
                "properties",
                Map.of("p", "v"),
                "deliverAfterMs",
                "1500",
                "eventTime",
                "2026-01-02T03:04:05Z",
                "timeoutMs",
                2000));

        assertThat(message.topic()).isEqualTo("orders");
        assertThat(message.key()).isEqualTo("42");
        assertThat(new String(message.value())).isEqualTo("{\"a\":1}");
        assertThat(message.properties()).containsExactlyEntriesOf(Map.of("p", "v"));
        assertThat(message.deliverAfter()).isEqualTo(Duration.ofMillis(1500));
        assertThat(message.eventTime()).isEqualTo(Instant.parse("2026-01-02T03:04:05Z"));
        assertThat(message.timeout()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void absentValueIsAnEmptyPayload() {
        assertThat(build(Map.of("topic", "t")).value()).isEmpty();
    }

    @Test
    void deliverAtTakesEpochMillisDatesAndInstants() {
        assertThat(build(Map.of("topic", "t", "deliverAt", 5000L)).deliverAt()).isEqualTo(Instant.ofEpochMilli(5000));
        assertThat(build(Map.of("topic", "t", "deliverAt", new Date(7000))).deliverAt())
                .isEqualTo(Instant.ofEpochMilli(7000));
        assertThat(build(Map.of("topic", "t", "deliverAt", "1970-01-01T00:00:09Z"))
                        .deliverAt())
                .isEqualTo(Instant.ofEpochMilli(9000));
    }

    @Test
    void malformedParametersFailLoudly() {
        assertThatThrownBy(() -> build(Map.of())).hasMessageContaining("'topic' is required");
        assertThatThrownBy(() -> build(Map.of("topic", " "))).hasMessageContaining("'topic' is required");
        assertThatThrownBy(() -> build(Map.of("topic", "t", "deliverAfterMs", "soon")))
                .hasMessageContaining("'deliverAfterMs' must be a number");
        assertThatThrownBy(() -> build(Map.of("topic", "t", "deliverAfterMs", 1, "deliverAt", 2)))
                .hasMessageContaining("mutually exclusive");
        assertThatThrownBy(() -> build(Map.of("topic", "t", "deliverAfterMs", -1)))
                .hasMessageContaining("must not be negative");
        assertThatThrownBy(() -> build(Map.of("topic", "t", "eventTime", "yesterday")))
                .hasMessageContaining("'eventTime' must be epoch milliseconds or an ISO-8601 instant");
        assertThatThrownBy(() -> build(Map.of("topic", "t", "properties", "x"))).hasMessageContaining("must be a map");
        Map<String, Object> nullProperty = new HashMap<>();
        nullProperty.put("p", null);
        assertThatThrownBy(() -> build(Map.of("topic", "t", "properties", nullProperty)))
                .hasMessageContaining("property 'p' has no value");
        assertThatThrownBy(() -> build(Map.of("topic", "t", "traceparent", "x")))
                .hasMessageContaining("not a W3C traceparent");
        assertThatThrownBy(() -> build(Map.of("topic", "t", "timeoutMs", 0))).hasMessageContaining("positive");
    }

    @Test
    void explicitPropertiesOverrideTheProcessProperties() {
        OutboundMessage message = OutboundMessage.builder("t")
                .property("a", "1")
                .property("a", "2")
                .build();

        assertThat(message.properties()).containsEntry("a", "2");
    }

    @Test
    void unknownPassThroughPropertiesAreRejected() {
        assertThatThrownBy(() -> ClientSettings.requireKnown(
                        ConsumerConfigurationData.class, Set.of("receiverQueueSize", "recieverQueueSise"), "consumer"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("[recieverQueueSise]");
        ClientSettings.requireKnown(ConsumerConfigurationData.class, Set.of("receiverQueueSize"), "consumer");
    }

    @Test
    void theConfigurationFieldsTheExtensionSetsStillExistInThePulsarClient() {
        ClientSettings.requireKnown(
                org.apache.pulsar.client.impl.conf.ClientConfigurationData.class,
                Set.of("serviceUrl", "operationTimeoutMs", "connectionTimeoutMs", "requestTimeoutMs"),
                "client");
        ClientSettings.requireKnown(
                org.apache.pulsar.client.impl.conf.ProducerConfigurationData.class,
                Set.of("topicName", "batchingEnabled", "blockIfQueueFull", "sendTimeoutMs"),
                "producer");
        ClientSettings.requireKnown(
                ConsumerConfigurationData.class,
                Set.of(
                        "topicNames",
                        "topicsPattern",
                        "subscriptionName",
                        "subscriptionType",
                        "subscriptionInitialPosition",
                        "negativeAckRedeliveryDelayMicros",
                        "deadLetterPolicy",
                        "retryEnable",
                        "consumerName"),
                "consumer");
    }

    @Test
    void urlsAreRedactedAndConflictingClientPropertiesRefused() {
        assertThat(io.github.kthoms.operaton.connector.pulsar.internal.Values.redactUrl(
                        "https://user:secret@broker.example:8443/path"))
                .isEqualTo("https://***@broker.example:8443/path");
        assertThat(io.github.kthoms.operaton.connector.pulsar.internal.Values.redactUrl("pulsar://broker:6650"))
                .isEqualTo("pulsar://broker:6650");
        assertThatThrownBy(() -> ClientSettings.createClient(
                        "pulsar://localhost:1", "token", Map.of("authPluginClassName", "x"), 1000))
                .hasMessageContaining("authToken cannot be combined");
        assertThatThrownBy(() -> ClientSettings.createClient(
                        "pulsar://localhost:1", null, Map.of("serviceUrl", "pulsar://other:6650"), 1000))
                .hasMessageContaining("'serviceUrl' is set by the serviceUrl setting");
    }

    @Test
    void clientCreationRequiresAServiceUrl() {
        assertThatThrownBy(() -> ClientSettings.createClient(" ", null, Map.of(), 1000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("serviceUrl is required");
        assertThatThrownBy(() -> ClientSettings.createClient("pulsar://localhost:1", null, Map.of("bogus", "x"), 1000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("[bogus]");
    }
}
