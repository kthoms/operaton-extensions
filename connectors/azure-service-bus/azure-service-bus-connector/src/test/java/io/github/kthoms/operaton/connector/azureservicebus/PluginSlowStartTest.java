/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.azureservicebus.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.OutboundMessage;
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
 * A consumer start that blocks in its check of the entity (a namespace that accepts connections and never answers) must
 * not block the registry lookup or a send through another connection of the same plugin.
 */
class PluginSlowStartTest {

    static final ServerSocket HANGING = hangingServer();
    static final List<Socket> ACCEPTED = new CopyOnWriteArrayList<>();
    static final AzureServiceBusConnectorPlugin PLUGIN = plugin();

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
                    "hanging-namespace");
            acceptor.setDaemon(true);
            acceptor.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static AzureServiceBusConnectorPlugin plugin() {
        AzureServiceBusConnectorPlugin plugin = EngineSupport.plugin();
        AzureConnectionConfig slow = EmulatorSupport.connectionConfigVia(HANGING.getLocalPort());
        slow.setSendTimeout(Duration.ofSeconds(30));
        slow.setStartupTimeout(Duration.ofSeconds(20));
        plugin.setConnections(Map.of("azure", EmulatorSupport.connectionConfig(), "slow", slow));
        plugin.setDefaultConnection("azure");
        plugin.setSubscriptions(List.of(InboundSubscription.builder("slow")
                .connection("slow")
                .queue("never-answers")
                .startProcess("wait-task")
                .build()));
        return plugin;
    }

    @Test
    void aSendAndTheRegistryLookupAreNotBlockedWhileAConsumerStarts() throws Exception {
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
        // the consumer is registered before it starts and the namespace accepted the connection: the start is blocked
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> !ACCEPTED.isEmpty());
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            AzureConnection connection = PLUGIN.getRegistry().connection("azure");
            OutboundMessage message = new OutboundMessage(
                    AzureConnection.Destination.queue("slowstart-target"),
                    "m-1",
                    "hello",
                    Map.of(),
                    null,
                    null,
                    null,
                    null,
                    null);
            assertThat(PLUGIN.getRegistry()
                            .sender()
                            .sendNow(connection, message)
                            .messageId())
                    .isEqualTo("m-1");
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
        assertThat(startFailure.get()).isInstanceOf(AzureServiceBusException.class);
        PLUGIN.close();
        assertThat(EmulatorSupport.receiveFromQueue("slowstart-target", 1, Duration.ofSeconds(30)))
                .hasSize(1);
    }
}
