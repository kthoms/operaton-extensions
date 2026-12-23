/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while after-commit sends hang (a namespace that accepts connections and never answers): closing
 * is bounded, and every event that was not confirmed is reported as failed exactly once, none vanishes. No emulator
 * needed.
 */
class AfterCommitCutOffTest {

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

    private static AzureEventHubsConnectorPlugin plugin() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString("Endpoint=sb://127.0.0.1:" + HANGING.getLocalPort()
                + ";SharedAccessKeyName=k;SharedAccessKey=c2VjcmV0;UseDevelopmentEmulator=true;");
        config.setEmulator(true);
        config.setSendTimeout(Duration.ofSeconds(3));
        config.setMaxRetries(0);
        AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin();
        plugin.setConnections(Map.of("azure", config));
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

    private static OutboundMessage event(String id, String partitionKey) {
        return new OutboundMessage("cutoff", id, "PAYLOAD", Map.of(), partitionKey, null, null);
    }

    @Test
    void closeIsBoundedAndEveryUnconfirmedEventIsReportedExactlyOnce() {
        AzureConnectionRegistry registry = PLUGIN.getRegistry();
        AzureConnection connection = registry.connection("azure");
        // three partition keys: three runs, sent one after another, so the later ones wait behind the hanging first
        ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .getCommandExecutorTxRequired()
                .execute(ctx -> {
                    registry.sender()
                            .sendAfterCommit(
                                    connection, List.of(event("e-1", "a"), event("e-2", "b"), event("e-3", "c")));
                    return null;
                });

        long begin = System.nanoTime();
        PLUGIN.close();
        Duration closing = Duration.ofNanos(System.nanoTime() - begin);

        // the send timeout is 3 s, the producers' close is bounded to 10 s
        assertThat(closing).isLessThan(Duration.ofSeconds(16));
        await().atMost(Duration.ofSeconds(20)).until(() -> FAILED.size() >= 3);
        assertThat(FAILED).extracting(OutboundMessage::messageId).containsExactlyInAnyOrder("e-1", "e-2", "e-3");
        assertThat(FAILURES)
                .allSatisfy(f ->
                        assertThat(f).hasMessageContaining("event hub 'cutoff'").hasMessageNotContaining("PAYLOAD"));
        // each event is reported by exactly one failure, whichever way the close and the send timeout interleave:
        // a run that was handed over says "outcome unknown", a run that was not says "never sent", or, when its turn
        // came after the connection had closed, "is closed"; a timeout is also legal: the first run's own send timeout
        // ends at the same instant as the close's wait, so it may win the race, and then it says "timeout" (the
        // connector's timer) or "retries exhausted (timeout)" (the client's try timer), never a bare class name.
        // All say why.
        assertThat(FAILURES)
                .allSatisfy(f -> assertThat(f.getMessage())
                        .containsAnyOf("never sent", "outcome unknown", "is closed", "timeout", "Timeout"));
        // nothing is reported twice, also not later
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).until(() -> FAILED.size() == 3);
        assertThat(FAILURES).hasSize(3);
    }
}
