/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.kafka.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.kafka.producer.KafkaRecordSender;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.producer.MockProducer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.connect.ConnectorRequestException;

/**
 * The per-call connection parameters ({@code bootstrapServers}, {@code producerProperties}): refused whenever the
 * engine has a producer, honoured only without one and then bounded. No broker is needed: a Kafka producer does not
 * connect on construction and these tests never send.
 */
class AdHocProducerTest {

    private static final String SECRET = "do-not-echo-me.example:9092";

    private final KafkaProduceConnector connector = new KafkaProduceConnector();

    @AfterEach
    void close() {
        connector.close();
    }

    private static KafkaRecordSender configured() {
        return new KafkaRecordSender(
                new MockProducer<byte[], byte[]>(), Duration.ofSeconds(1), DeliveryFailureHandler.logging());
    }

    @Test
    void connectionParametersAreRefusedWhenAProducerIsConfigured() {
        KafkaRecordSender engine = configured();
        connector.setSender(engine);

        assertThat(connector.resolveSender(new HashMap<>())).isSameAs(engine);
        for (Map<String, Object> parameters : java.util.List.of(
                Map.<String, Object>of("bootstrapServers", SECRET),
                Map.<String, Object>of("producerProperties", Map.of("security.protocol", SECRET)),
                Map.<String, Object>of(
                        "bootstrapServers", SECRET, "producerProperties", Map.of("security.protocol", SECRET)))) {
            assertThatThrownBy(() -> connector.resolveSender(new HashMap<>(parameters)))
                    .isInstanceOf(ConnectorRequestException.class)
                    .hasMessageContaining("configured on the engine")
                    .hasMessageContaining(
                            parameters.containsKey("bootstrapServers") ? "'bootstrapServers'" : "'producerProperties'")
                    .hasMessageNotContaining(SECRET);
        }
    }

    @Test
    void connectionParametersWorkWhenNoProducerIsConfigured() {
        Map<String, Object> parameters = Map.of("bootstrapServers", "localhost:1");

        KafkaRecordSender first = connector.resolveSender(new HashMap<>(parameters));

        assertThat(connector.resolveSender(new HashMap<>(parameters))).isSameAs(first);
        assertThat(connector.resolveSender(
                        new HashMap<>(Map.of("bootstrapServers", "localhost:1", "producerProperties", Map.of()))))
                .isSameAs(first);
    }

    @Test
    void producerPropertiesNeedBootstrapServers() {
        assertThatThrownBy(() -> connector.resolveSender(new HashMap<>(Map.of("producerProperties", Map.of()))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("needs the 'bootstrapServers' parameter");
    }

    @Test
    void adHocProducersAreBoundedAndSlotsFreedByFailedBuilds() {
        // a build that fails must not keep its slot
        for (int i = 0; i < KafkaProduceConnector.MAX_AD_HOC_PRODUCERS + 2; i++) {
            assertThatThrownBy(() -> connector.resolveSender(new HashMap<>(Map.of("bootstrapServers", "no-port-here"))))
                    .isNotInstanceOf(ConnectorRequestException.class);
        }
        for (int i = 0; i < KafkaProduceConnector.MAX_AD_HOC_PRODUCERS; i++) {
            connector.resolveSender(new HashMap<>(Map.of("bootstrapServers", "localhost:" + (10 + i))));
        }

        assertThatThrownBy(() -> connector.resolveSender(new HashMap<>(Map.of("bootstrapServers", SECRET))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("maximum")
                .hasMessageNotContaining(SECRET);
        // an already cached one is still served at the bound
        connector.resolveSender(new HashMap<>(Map.of("bootstrapServers", "localhost:10")));
    }

    @Test
    void everyRequestFailsAfterClose() {
        connector.resolveSender(new HashMap<>(Map.of("bootstrapServers", "localhost:1")));

        connector.close();

        assertThatThrownBy(() -> connector.resolveSender(new HashMap<>(Map.of("bootstrapServers", "localhost:1"))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("is closed");
        assertThatThrownBy(() -> connector.resolveSender(new HashMap<>()))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("is closed");
    }

    @Test
    void afterTheEngineProducerIsReleasedConnectionParametersStayRefused() {
        KafkaRecordSender engine = configured();
        connector.setSender(engine);

        connector.release(engine);

        assertThatThrownBy(() -> connector.resolveSender(new HashMap<>(Map.of("bootstrapServers", SECRET))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("is closed")
                .hasMessageNotContaining(SECRET);
        // a new engine producer reopens the connector
        KafkaRecordSender next = configured();
        connector.setSender(next);
        assertThat(connector.resolveSender(new HashMap<>())).isSameAs(next);
        // releasing an old, replaced producer does not close the new one's connector
        connector.release(engine);
        assertThat(connector.resolveSender(new HashMap<>())).isSameAs(next);
        // when the engine producer is gone without a close (never wired again), the latch still refuses
        connector.setSender(null);
        assertThatThrownBy(() -> connector.resolveSender(new HashMap<>(Map.of("bootstrapServers", SECRET))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("not available")
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void onlyTuningPropertiesAreAllowedAndRefusedByKeyName() {
        for (String key : java.util.List.of(
                "security.protocol",
                "sasl.jaas.config",
                "ssl.endpoint.identification.algorithm",
                "interceptor.classes",
                "metric.reporters",
                "partitioner.class",
                "sasl.login.callback.handler.class",
                "bootstrap.servers")) {
            assertThatThrownBy(() -> connector.resolveSender(new HashMap<>(
                            Map.of("bootstrapServers", "localhost:1", "producerProperties", Map.of(key, SECRET)))))
                    .isInstanceOf(ConnectorRequestException.class)
                    .hasMessageContaining("'" + key + "'")
                    .hasMessageNotContaining(SECRET);
        }
        for (String key : KafkaProduceConnector.ALLOWED_PRODUCER_PROPERTIES) {
            assertThat(KafkaProduceConnector.ALLOWED_PRODUCER_PROPERTIES).contains(key);
        }
        connector.resolveSender(new HashMap<>(Map.of(
                "bootstrapServers", "localhost:1", "producerProperties", Map.of("acks", "1", "linger.ms", "5"))));
    }

    @Test
    void releaseRemovesTheEngineProducerAndClosesAdHocOnes() {
        KafkaRecordSender engine = configured();
        connector.setSender(engine);

        connector.release(engine);

        assertThatThrownBy(() -> connector.resolveSender(new HashMap<>())).hasMessageContaining("is closed");
    }
}
