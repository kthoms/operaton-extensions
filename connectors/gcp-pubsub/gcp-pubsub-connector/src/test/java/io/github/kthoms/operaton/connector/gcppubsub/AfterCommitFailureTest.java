/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.GcpDeliveryException;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** A topic that cannot be published to: the process stays committed, the failure is reported. */
class AfterCommitFailureTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();

    static final GcpPubSubConnectorPlugin PLUGIN = failing();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static GcpPubSubConnectorPlugin failing() {
        EmulatorSupport.ensureStarted();
        GcpPubSubConnectorPlugin plugin = new GcpPubSubConnectorPlugin();
        plugin.setConnections(Map.of("gcp", EmulatorSupport.connectionConfig()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED.add(message.topic()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish.bpmn")
    void processIsCommittedAndTheFailureHandlerIsCalled() {
        String missing = EmulatorSupport.unique("missing");

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pubsub-publish", Variables.putValue("topic", missing).putValue("payload", "x"));

        // the publish is handed to the client and fails some time after the command returned
        org.awaitility.Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(FAILED)
                        .containsExactly("projects/" + EmulatorSupport.PROJECT + "/topics/" + missing));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void immediatePublishReportsTheFailureAndNamesTheTopic() {
        String missing = EmulatorSupport.unique("missing-now");
        GcpConnection connection = PLUGIN.getRegistry().connection("gcp");
        OutboundMessage message = new OutboundMessage(connection.topic(missing).toString(), "x", Map.of(), null);

        assertThatThrownBy(() -> PLUGIN.getRegistry().sender().sendNow(connection, message))
                .isInstanceOf(GcpDeliveryException.class)
                .hasMessageContaining(missing)
                .hasMessageContaining("NOT_FOUND");
    }

    @Test
    void anOrderingKeyIsResumedAfterAFailureSoThatTheNextPublishWorks() {
        String topic = EmulatorSupport.unique("late");
        GcpConnection connection = PLUGIN.getRegistry().connection("gcp");
        OutboundMessage message = new OutboundMessage(connection.topic(topic).toString(), "x", Map.of(), "key-1");
        assertThatThrownBy(() -> PLUGIN.getRegistry().sender().sendNow(connection, message))
                .isInstanceOf(GcpDeliveryException.class);

        // the topic now exists; without resumePublish the library would refuse every message with this key
        createTopicNamed(topic);

        assertThat(PLUGIN.getRegistry().sender().sendNow(connection, message).messageId())
                .isNotBlank();
    }

    private static void createTopicNamed(String name) {
        try (var admin = com.google.cloud.pubsub.v1.TopicAdminClient.create(
                com.google.cloud.pubsub.v1.TopicAdminSettings.newBuilder()
                        .setTransportChannelProvider(com.google.api.gax.rpc.FixedTransportChannelProvider.create(
                                com.google.api.gax.grpc.GrpcTransportChannel.create(
                                        io.grpc.ManagedChannelBuilder.forTarget(EmulatorSupport.endpoint())
                                                .usePlaintext()
                                                .build())))
                        .setCredentialsProvider(com.google.api.gax.core.NoCredentialsProvider.create())
                        .build())) {
            admin.createTopic(com.google.pubsub.v1.TopicName.of(EmulatorSupport.PROJECT, name));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void anUnreachableEmulatorFailsAfterThePublishTimeout() {
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost("localhost:1");
        config.setProjectId("p");
        config.setPublishTimeout(Duration.ofSeconds(10));
        try (GcpConnectionRegistry registry =
                new GcpConnectionRegistry(Map.of("down", config), null, DeliveryFailureHandler.logging())) {
            GcpConnection connection = registry.connection("down");
            OutboundMessage message = new OutboundMessage(connection.topic("t").toString(), "x", Map.of(), null);

            assertThatThrownBy(() -> registry.sender().sendNow(connection, message))
                    .isInstanceOf(GcpDeliveryException.class)
                    .hasMessageContaining("projects/p/topics/t")
                    .hasMessageContaining("down");
        }
    }
}
