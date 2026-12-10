/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azureservicebus.outbound.AzureDeliveryException;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.OutboundMessage;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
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

/**
 * Closing the plugin while after-commit sends hang (a namespace that accepts connections and never answers): closing
 * is bounded, and every message that was not confirmed is reported as failed, none vanishes.
 */
class AfterCommitCutOffTest {

    static final ServerSocket HANGING = hangingServer();
    static final List<Socket> ACCEPTED = new CopyOnWriteArrayList<>();
    static final List<OutboundMessage> FAILED_MESSAGES = new CopyOnWriteArrayList<>();
    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();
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
        AzureServiceBusConnectorPlugin plugin = new AzureServiceBusConnectorPlugin();
        plugin.setConnections(Map.of("azure", EmulatorSupport.connectionConfigVia(HANGING.getLocalPort())));
        plugin.setDeliveryFailureHandler((message, failure) -> {
            FAILED_MESSAGES.add(message);
            FAILURES.add(failure);
        });
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @AfterAll
    static void close() throws IOException {
        HANGING.close();
        for (Socket socket : ACCEPTED) {
            socket.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send-sequence.bpmn")
    void closeIsBoundedAndEveryUnconfirmedMessageIsReported() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send-sequence",
                        Variables.putValue("queue", "send-close-cutoff").putValue("count", 3));

        long begin = System.nanoTime();
        PLUGIN.close();
        Duration closing = Duration.ofNanos(System.nanoTime() - begin);

        // the send timeout is 5 s, the senders' close is bounded to 10 s
        assertThat(closing).isLessThan(Duration.ofSeconds(20));
        await().atMost(Duration.ofSeconds(10)).until(() -> FAILED_MESSAGES.size() == 3);
        assertThat(FAILED_MESSAGES).extracting(m -> m.destination().name()).containsOnly("send-close-cutoff");
        assertThat(FAILURES).allSatisfy(f -> assertThat(f).hasMessageContaining("queue 'send-close-cutoff'"));
    }
}
