/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionConfig;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubConnectorPlugin;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundSubscription;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * A stop (Spring's shutdown) must reach a start that is still running: the lifecycle holds no lock of its own. The start
 * blocks against an endpoint that accepts connections and never answers.
 */
class GcpPubSubInboundLifecycleTest {

    @Test
    void stopReachesAStartThatIsStillBlockedAndIsRunningReportsWithoutWaiting() throws Exception {
        List<Socket> accepted = new CopyOnWriteArrayList<>();
        ServerSocket hanging = new ServerSocket(0);
        Thread acceptor = new Thread(
                () -> {
                    while (!hanging.isClosed()) {
                        try {
                            accepted.add(hanging.accept());
                        } catch (IOException e) {
                            return;
                        }
                    }
                },
                "hanging-endpoint");
        acceptor.setDaemon(true);
        acceptor.start();
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost("localhost:" + hanging.getLocalPort());
        config.setProjectId("p");
        GcpPubSubConnectorPlugin plugin = new GcpPubSubConnectorPlugin();
        plugin.setConnections(Map.of("gcp", config));
        plugin.setAutoStartConsumers(false);
        plugin.setSubscriptions(List.of(InboundSubscription.builder("slow")
                .subscription("never-answers")
                .startProcess("p")
                .build()));
        ProcessEngine engine = new StandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:gcp-lifecycle-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000")
                .setJobExecutorActivate(false)
                .setDatabaseSchemaUpdate("true")
                .buildProcessEngine();
        GcpPubSubInboundLifecycle lifecycle = new GcpPubSubInboundLifecycle(plugin, engine);
        AtomicReference<Throwable> startFailure = new AtomicReference<>();
        Thread starter = new Thread(
                () -> {
                    try {
                        lifecycle.start();
                    } catch (RuntimeException e) {
                        startFailure.set(e);
                    }
                },
                "test-starter");
        starter.setDaemon(true);
        try {
            starter.start();
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while ((plugin.getConsumers().isEmpty() || accepted.isEmpty()) && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(accepted).isNotEmpty();
            assertThat(starter.isAlive()).as("the start is blocked").isTrue();

            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                assertThat(lifecycle.isRunning()).isFalse();
                lifecycle.stop();
            });
            assertThat(plugin.getConsumers()).isEmpty();

            for (Socket socket : accepted) {
                socket.close();
            }
            starter.join(90_000);
            assertThat(starter.isAlive()).isFalse();
            assertThat(startFailure.get()).isNotNull();
            assertThat(lifecycle.isRunning()).isFalse();
        } finally {
            hanging.close();
            plugin.close();
            engine.close();
        }
    }
}
