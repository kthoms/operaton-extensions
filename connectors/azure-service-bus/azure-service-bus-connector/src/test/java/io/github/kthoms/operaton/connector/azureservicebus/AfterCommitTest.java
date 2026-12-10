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
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The after-commit send of a namespace that accepts connections and never answers: the engine command must return at
 * once (the listener runs while the engine holds its database connection and job thread), and the failure reaches the
 * failure handler later, on a client thread, without the payload. A handler that throws does not hide later failures.
 */
class AfterCommitTest {

    static final ServerSocket HANGING = hangingServer();
    static final List<Socket> ACCEPTED = new CopyOnWriteArrayList<>();
    static final List<OutboundMessage> FAILED_MESSAGES = new CopyOnWriteArrayList<>();
    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();
    static final AtomicInteger HANDLER_CALLS = new AtomicInteger();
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
            if (HANDLER_CALLS.incrementAndGet() == 1) {
                throw new IllegalStateException("the handler itself fails");
            }
        });
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @AfterAll
    static void close() throws IOException {
        PLUGIN.close();
        HANGING.close();
        for (Socket socket : ACCEPTED) {
            socket.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send-class-delegate.bpmn")
    void theCommitDoesNotWaitForTheNamespaceAndTheFailureIsReportedLater() {
        String secret = "PAYLOAD-" + System.nanoTime();

        long start = System.nanoTime();
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send-class-delegate",
                        Variables.putValue("queue", "send-unreachable").putValue("payload", secret));
        Duration commit = Duration.ofNanos(System.nanoTime() - start);

        // the send timeout is 5 seconds: a send inside the listener would not have returned before it
        assertThat(commit).isLessThan(Duration.ofSeconds(3));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();

        await().atMost(Duration.ofSeconds(60)).until(() -> HANDLER_CALLS.get() >= 1);
        assertThat(FAILED_MESSAGES.get(0).destination().name()).isEqualTo("send-unreachable");
        assertThat(FAILURES.get(0))
                .hasMessageContaining("queue 'send-unreachable'")
                .hasMessageContaining("connection 'azure'")
                .hasMessageNotContaining(secret);
        assertThat(FAILED_MESSAGES.get(0).toString()).doesNotContain(secret);
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send-class-delegate.bpmn")
    void aHandlerThatThrewDoesNotStopTheReportingOfLaterFailures() {
        int before = HANDLER_CALLS.get();
        for (int i = 0; i < 2; i++) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "servicebus-send-class-delegate",
                            Variables.putValue("queue", "send-unreachable").putValue("payload", "x" + i));
        }
        await().atMost(Duration.ofSeconds(60)).until(() -> HANDLER_CALLS.get() >= before + 2);
        assertThat(FAILURES).hasSizeGreaterThanOrEqualTo(2);
    }
}
