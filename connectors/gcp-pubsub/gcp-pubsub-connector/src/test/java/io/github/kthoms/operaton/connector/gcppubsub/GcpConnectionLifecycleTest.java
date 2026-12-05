/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.cloud.pubsub.v1.Publisher;
import com.google.pubsub.v1.TopicName;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.GcpDeliveryException;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import io.grpc.ManagedChannel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Channels, publishers and failures around {@link GcpConnection#close()} (no server needed: nothing connects). */
class GcpConnectionLifecycleTest {

    private static GcpConnectionRegistry registry() {
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost("localhost:1");
        config.setProjectId("p");
        return new GcpConnectionRegistry(Map.of("gcp", config), null, DeliveryFailureHandler.logging());
    }

    @Test
    void closingTheConnectionClosesTheChannelsOfItsPublishersAndSubscribers() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.publisher(TopicName.of("p", "t1"));
        connection.publisher(TopicName.of("p", "t2"));
        connection.newSubscriber(connection.subscription("s"), (message, consumer) -> {}, builder -> {});
        List<ManagedChannel> channels = connection.channels();
        assertThat(channels).hasSize(3);
        assertThat(channels).noneMatch(ManagedChannel::isShutdown);

        registry.close();

        assertThat(channels).allMatch(ManagedChannel::isShutdown);
    }

    @Test
    void aPublisherAfterCloseFailsLoudlyAndCreatesNothing() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.close();

        assertThatThrownBy(() -> connection.publisher(TopicName.of("p", "t")))
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("'gcp' is closed");
        assertThat(connection.channels()).isEmpty();
        registry.close();
    }

    @Test
    void sendNowOnAShutDownPublisherFailsWithATopicAndConnectionNamingException() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        TopicName topic = TopicName.of("p", "shut");
        Publisher publisher = connection.publisher(topic);
        publisher.shutdown();
        OutboundMessage message = new OutboundMessage(topic.toString(), "x", Map.of(), null);

        assertThatThrownBy(() -> registry.sender().sendNow(connection, message))
                .isInstanceOf(GcpDeliveryException.class)
                .hasMessageContaining("projects/p/topics/shut")
                .hasMessageContaining("'gcp'")
                .hasMessageContaining("connection closed before the message was sent")
                .hasRootCauseInstanceOf(IllegalStateException.class);
        registry.close();
    }

    @Test
    void sendNowOnAClosedConnectionFailsWithADeliveryException() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.close();
        OutboundMessage message = new OutboundMessage("projects/p/topics/t", "x", Map.of(), null);

        assertThatThrownBy(() -> registry.sender().sendNow(connection, message))
                .isInstanceOf(GcpDeliveryException.class)
                .hasMessageContaining("projects/p/topics/t")
                .hasMessageContaining("is closed");
        registry.close();
    }
}
