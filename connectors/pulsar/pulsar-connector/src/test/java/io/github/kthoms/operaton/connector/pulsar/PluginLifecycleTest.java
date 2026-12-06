/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.pulsar.connector.PulsarProduceConnector;
import io.github.kthoms.operaton.connector.pulsar.consumer.InboundSubscription;
import io.github.kthoms.operaton.connector.pulsar.consumer.SubscriptionKind;
import io.github.kthoms.operaton.connector.pulsar.internal.ConnectorWiring;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.Connectors;

/** Start, stop and close of the plugin with automatically started consumers, against a real broker. */
class PluginLifecycleTest {

    static final PulsarBroker BROKER = PulsarBroker.start();

    static final String TOPIC = PulsarBroker.topic("lifecycle-start");

    static final PulsarConnectorPlugin PLUGIN = autoStarting();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static PulsarConnectorPlugin autoStarting() {
        PulsarConnectorPlugin plugin = new PulsarConnectorPlugin();
        plugin.setServiceUrl(BROKER.serviceUrl());
        plugin.setSubscriptions(List.of(InboundSubscription.builder("lifecycle")
                .topics(TOPIC)
                .startProcess("wait-task")
                .businessKey("$.id")
                .build()));
        return plugin;
    }

    @AfterAll
    static void closeAll() {
        PLUGIN.close();
        BROKER.close();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void consumersStartWithTheEngineAndPluginCloseDetachesTheConnector() {
        assertThat(PLUGIN.getConsumers()).hasSize(1);
        assertThat(PLUGIN.isHealthy()).isTrue();
        assertThat(PLUGIN.getConsumerFailures()).isEmpty();
        BROKER.send(TOPIC, "k", "{\"id\":\"lc-1\"}");
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("lc-1")
                                .count())
                        .isEqualTo(1));
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already started");

        PLUGIN.stopConsumers();
        assertThat(PLUGIN.getConsumers()).isEmpty();
    }

    @Test
    void unwiringDetachesTheConnectorOnlyFromTheSenderItWasGiven() {
        PulsarProduceConnector connector = (PulsarProduceConnector) Connectors.getConnector("pulsar-produce");
        PulsarConnectorPlugin other = new PulsarConnectorPlugin();
        other.setServiceUrl(BROKER.serviceUrl());
        try {
            ConnectorWiring.wire(PLUGIN.getSender());
            ConnectorWiring.unwire(other.getSender());
            // still wired to the engine's sender: a request naming its own broker is refused, not "no client"
            assertThatThrownBy(() -> connector
                            .createRequest()
                            .with("serviceUrl", "pulsar://x:1")
                            .topic("t")
                            .execute())
                    .hasMessageContaining("refused");

            ConnectorWiring.unwire(PLUGIN.getSender());
            assertThatThrownBy(() -> connector.createRequest().topic("t").execute())
                    .hasMessageContaining("No Pulsar client configured");
        } finally {
            ConnectorWiring.wire(PLUGIN.getSender());
            other.close();
        }
    }

    @Test
    void failingSecondSubscriptionStopsTheFirstAndThrows() {
        String topic = PulsarBroker.topic("lifecycle-rollback");
        PulsarConnectorPlugin plugin = new PulsarConnectorPlugin();
        plugin.setServiceUrl(BROKER.serviceUrl());
        plugin.setAutoStartConsumers(false);
        InboundSubscription first = InboundSubscription.builder("one")
                .topics(topic)
                .subscriptionName("same")
                .kind(SubscriptionKind.EXCLUSIVE)
                .startProcess("wait-task")
                .build();
        InboundSubscription second = InboundSubscription.builder("two")
                .topics(topic)
                .subscriptionName("same")
                .kind(SubscriptionKind.EXCLUSIVE)
                .startProcess("wait-task")
                .build();
        plugin.setSubscriptions(List.of(first, second));
        try {
            assertThatThrownBy(() -> plugin.startConsumers(engine.getProcessEngine()))
                    .hasMessageContaining("cannot subscribe");

            assertThat(plugin.getConsumers()).isEmpty();
        } finally {
            plugin.close();
        }
    }

    @Test
    void senderRequiresAServiceUrl() {
        PulsarConnectorPlugin plugin = new PulsarConnectorPlugin();

        assertThatThrownBy(plugin::getSender)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("serviceUrl is required");
    }
}
