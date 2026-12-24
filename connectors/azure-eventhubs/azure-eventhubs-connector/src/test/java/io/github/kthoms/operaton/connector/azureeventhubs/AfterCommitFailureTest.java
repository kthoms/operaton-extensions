/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azureeventhubs.outbound.AzureDeliveryException;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.OutboundMessage;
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
 * Round 3: a namespace that accepts connections and never answers, and one that refuses them. The engine command must
 * return at once for an after-commit send (the listener runs while the engine holds its database connection and job
 * thread), the failure reaches the failure handler later without the payload or the key, and an immediate send fails
 * within the send timeout. No emulator needed.
 */
class AfterCommitFailureTest {

    private static final String KEY = "TopSecretKey42";

    static final ServerSocket HANGING = hangingServer();
    static final List<Socket> ACCEPTED = new CopyOnWriteArrayList<>();
    static final List<OutboundMessage> FAILED = new CopyOnWriteArrayList<>();
    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();
    static final AzureEventHubsConnectorPlugin PLUGIN = plugin();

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

    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static AzureConnectionConfig connection(int port) {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString("Endpoint=sb://127.0.0.1:" + port + ";SharedAccessKeyName=k;SharedAccessKey=" + KEY
                + ";UseDevelopmentEmulator=true;");
        config.setEmulator(true);
        config.setSendTimeout(Duration.ofSeconds(2));
        config.setMaxRetries(0);
        return config;
    }

    private static AzureEventHubsConnectorPlugin plugin() {
        AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin();
        plugin.setConnections(Map.of("azure", connection(HANGING.getLocalPort()), "refused", connection(closedPort())));
        plugin.setDefaultConnection("azure");
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((message, failure) -> {
            FAILED.add(message);
            FAILURES.add(failure);
        });
        return plugin;
    }

    @AfterAll
    static void closeAll() throws IOException {
        PLUGIN.close();
        HANGING.close();
        for (Socket socket : ACCEPTED) {
            socket.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void anUnansweredAfterCommitSendDoesNotBlockTheCommitAndIsReportedWithoutPayloadOrKey() {
        FAILED.clear();
        FAILURES.clear();
        long start = System.nanoTime();

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send",
                        Variables.putValue("eventHub", "telemetry").putValue("message", "PAYLOAD-SECRET"));

        // the command returned long before the 2 second send timeout
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        await().atMost(Duration.ofSeconds(60)).until(() -> !FAILURES.isEmpty());
        assertThat(FAILED)
                .singleElement()
                .satisfies(m -> assertThat(m.toString()).doesNotContain("PAYLOAD-SECRET"));
        // the connector's timeout or the client's try timeout after zero retries: either way the reason says timeout
        assertThat(FAILURES.get(0).getMessage())
                .contains("event hub 'telemetry'")
                .contains("timeout")
                .doesNotContain("PAYLOAD-SECRET")
                .doesNotContain(KEY);
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void anImmediateSendToANamespaceThatNeverAnswersFailsWithinTheSendTimeoutAndLeavesNoInstance() {
        long start = System.nanoTime();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "eventhubs-send",
                                Variables.putValue("eventHub", "telemetry")
                                        .putValue("message", "PAYLOAD-SECRET")
                                        .putValue("deliveryMode", "IMMEDIATE")))
                .satisfies(e -> {
                    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                        assertThat(String.valueOf(cause.getMessage()))
                                .doesNotContain("PAYLOAD-SECRET")
                                .doesNotContain(KEY);
                    }
                })
                .hasStackTraceContaining("AzureDeliveryException");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(30));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aConnectionThatRefusesIsReportedToo() {
        FAILED.clear();
        FAILURES.clear();
        AzureConnection refused = PLUGIN.getRegistry().connection("refused");
        OutboundMessage message =
                new OutboundMessage("telemetry", "id-1", "PAYLOAD-SECRET", Map.of(), null, null, null);

        assertThatThrownBy(() -> PLUGIN.getRegistry().sender().sendNow(refused, message))
                .isInstanceOf(AzureDeliveryException.class)
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("PAYLOAD-SECRET")
                        .doesNotContain(KEY));
    }

    @Test
    void anAsyncSendToANamespaceThatNeverAnswersFailsWithinTheSendTimeoutWithoutPayloadOrKey() {
        AzureConnectionRegistry registry =
                new AzureConnectionRegistry(Map.of("c", connection(HANGING.getLocalPort())), null, (m, f) -> {});
        try {
            AzureConnection connection = registry.connection("c");
            OutboundMessage message =
                    new OutboundMessage("telemetry", "id-2", "PAYLOAD-SECRET", Map.of(), null, null, null);

            var future = registry.sender().sendAsync(connection, List.of(message));

            await().atMost(Duration.ofSeconds(60)).until(future::isDone);
            assertThat(future).isCompletedExceptionally();
            assertThatThrownBy(future::join)
                    .hasCauseInstanceOf(AzureDeliveryException.class)
                    .satisfies(e -> assertThat(String.valueOf(e.getCause().getMessage()))
                            .contains("timeout")
                            .doesNotContain("PAYLOAD-SECRET")
                            .doesNotContain(KEY));
        } finally {
            registry.close();
        }
    }
}
