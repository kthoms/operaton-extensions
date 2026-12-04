/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A consumer start that blocks in its admin call (an endpoint that accepts connections and never answers) must not
 * block the registry lookup or a publish through another connection of the same plugin.
 */
class PluginSlowStartTest {

    static final ServerSocket HANGING = hangingServer();
    static final List<Socket> ACCEPTED = new CopyOnWriteArrayList<>();
    static final GcpPubSubConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static ServerSocket hangingServer() {
        try {
            ServerSocket server = new ServerSocket(0);
            Thread acceptor = new Thread(
                    () -> {
                        while (!server.isClosed()) {
                            try {
                                ACCEPTED.add(server.accept());
                            } catch (IOException e) {
                                return;
                            }
                        }
                    },
                    "hanging-endpoint");
            acceptor.setDaemon(true);
            acceptor.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static GcpPubSubConnectorPlugin plugin() {
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();
        GcpConnectionConfig slow = new GcpConnectionConfig();
        slow.setEmulatorHost("localhost:" + HANGING.getLocalPort());
        slow.setProjectId(EmulatorSupport.PROJECT);
        plugin.setConnections(Map.of("gcp", EmulatorSupport.connectionConfig(), "slow", slow));
        plugin.setDefaultConnection("gcp");
        plugin.setSubscriptions(List.of(InboundSubscription.builder("slow")
                .connection("slow")
                .subscription("never-answers")
                .startProcess("wait-task")
                .build()));
        return plugin;
    }

    @Test
    void aPublishAndTheRegistryLookupAreNotBlockedWhileAConsumerStarts() throws Exception {
        String topic = EmulatorSupport.createTopic("slowstart");
        AtomicReference<Throwable> startFailure = new AtomicReference<>();
        Thread starter = new Thread(
                () -> {
                    try {
                        PLUGIN.startConsumers(engine.getProcessEngine());
                    } catch (RuntimeException e) {
                        startFailure.set(e);
                    }
                },
                "test-starter");
        starter.setDaemon(true);
        starter.start();
        // the consumer is registered before it starts and the endpoint accepted the admin call: the start is blocked
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> !ACCEPTED.isEmpty());
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            GcpConnection connection = PLUGIN.getRegistry().connection("gcp");
            OutboundMessage message =
                    new OutboundMessage(connection.topic(topic).toString(), "hello", Map.of(), null);
            assertThat(PLUGIN.getRegistry()
                            .sender()
                            .sendNow(connection, message)
                            .messageId())
                    .isNotBlank();
        });
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already start");

        // let the blocked start fail: it ends within the client's own timeouts
        HANGING.close();
        for (Socket socket : ACCEPTED) {
            socket.close();
        }
        starter.join(90_000);
        assertThat(starter.isAlive()).isFalse();
        assertThat(startFailure.get()).isInstanceOf(GcpPubSubException.class);
        PLUGIN.close();
    }
}
