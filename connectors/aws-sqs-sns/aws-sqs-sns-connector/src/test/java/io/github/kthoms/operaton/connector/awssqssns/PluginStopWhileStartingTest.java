/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundSubscription;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * {@code stopConsumers} while {@code startConsumers} is in its loop: the loop stops early (no later consumer is
 * created), and no second start is accepted while the first one is still running.
 */
class PluginStopWhileStartingTest {

    static final CountDownLatch PROCEED = new CountDownLatch(1);
    static final List<Socket> ACCEPTED = new CopyOnWriteArrayList<>();
    static final ServerSocket PROXY = delayedProxy();
    static final String[] QUEUES = queues();
    static final AwsSqsSnsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    /** Accepts connections and forwards them to LocalStack only after {@link #PROCEED} was released. */
    private static ServerSocket delayedProxy() {
        try {
            ServerSocket server = new ServerSocket(0);
            URI target = URI.create(LocalStackSupport.endpoint());
            Thread acceptor = new Thread(
                    () -> {
                        while (!server.isClosed()) {
                            try {
                                Socket client = server.accept();
                                ACCEPTED.add(client);
                                Thread forward = new Thread(
                                        () -> forward(client, target.getHost(), target.getPort()), "proxy-conn");
                                forward.setDaemon(true);
                                forward.start();
                            } catch (IOException e) {
                                return;
                            }
                        }
                    },
                    "delayed-proxy");
            acceptor.setDaemon(true);
            acceptor.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void forward(Socket client, String host, int port) {
        try {
            PROCEED.await();
            Socket upstream = new Socket(host, port);
            Thread back = new Thread(() -> pump(upstream, client), "proxy-back");
            back.setDaemon(true);
            back.start();
            pump(client, upstream);
        } catch (IOException | InterruptedException e) {
            // the test is over or the client went away
        }
    }

    private static void pump(Socket from, Socket to) {
        try (InputStream in = from.getInputStream();
                OutputStream out = to.getOutputStream()) {
            in.transferTo(out);
        } catch (IOException e) {
            // closed by the other side
        }
    }

    private static String[] queues() {
        String[] names = new String[3];
        for (int i = 0; i < names.length; i++) {
            names[i] = LocalStackSupport.createQueue("stopstart" + i);
        }
        return names;
    }

    private static AwsSqsSnsConnectorPlugin plugin() {
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        AwsConnectionConfig delayed = LocalStackSupport.connectionConfig();
        delayed.setEndpoint("http://localhost:" + PROXY.getLocalPort());
        plugin.setConnections(Map.of("aws", LocalStackSupport.connectionConfig(), "delayed", delayed));
        plugin.setDefaultConnection("aws");
        plugin.setSubscriptions(List.of(
                InboundSubscription.builder("first")
                        .queue(QUEUES[0])
                        .startProcess("wait-task")
                        .build(),
                // a queue name (not a URL) is looked up when the consumer starts: that call waits behind the proxy
                InboundSubscription.builder("second")
                        .connection("delayed")
                        .queue(queueName(QUEUES[1]))
                        .startProcess("wait-task")
                        .build(),
                InboundSubscription.builder("third")
                        .queue(QUEUES[2])
                        .startProcess("wait-task")
                        .build()));
        return plugin;
    }

    private static String queueName(String url) {
        return url.substring(url.lastIndexOf('/') + 1);
    }

    @Test
    void stopDuringStartEndsTheStartEarlyAndASecondStartIsRefusedWhileItRuns() throws Exception {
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
        // the first consumer runs, the second is registered and blocked in its queue lookup behind the proxy
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 2);
        await().atMost(Duration.ofSeconds(30)).until(() -> !ACCEPTED.isEmpty());

        Thread stopper = new Thread(PLUGIN::stopConsumers, "test-stopper");
        stopper.setDaemon(true);
        stopper.start();
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().isEmpty());
        assertThat(starter.isAlive()).isTrue();

        // the first start is still running: no second start, although the stop already cleared the list
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already starting");

        PROCEED.countDown();
        starter.join(60_000);
        stopper.join(60_000);

        assertThat(starter.isAlive()).isFalse();
        assertThat(stopper.isAlive()).isFalse();
        assertThat(startFailure.get()).isInstanceOf(IllegalStateException.class).hasMessageContaining("stopped while");
        // the third consumer was never created, and nothing is left running
        assertThat(PLUGIN.getConsumers()).isEmpty();
        PLUGIN.close();
        PROXY.close();
    }
}
