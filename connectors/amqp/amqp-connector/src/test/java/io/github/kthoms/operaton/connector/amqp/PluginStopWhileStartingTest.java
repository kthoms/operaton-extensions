/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.consumer.AmqpSubscription;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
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
    static final AmqpConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    /** Accepts connections and forwards them to the broker only after {@link #PROCEED} was released. */
    private static ServerSocket delayedProxy() {
        try {
            ServerSocket server = new ServerSocket(0);
            BrokerConfig target = RabbitBroker.config("main");
            Thread acceptor = new Thread(
                    () -> {
                        while (!server.isClosed()) {
                            try {
                                Socket client = server.accept();
                                ACCEPTED.add(client);
                                Thread forward =
                                        new Thread(() -> forward(client, target.host(), target.port()), "proxy-conn");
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
            names[i] = RabbitBroker.queue("stopstart" + i);
        }
        return names;
    }

    private static AmqpConnectorPlugin plugin() {
        AmqpConnectorPlugin plugin = EngineSupport.plugin();
        BrokerConfig main = RabbitBroker.config("main");
        BrokerConfig delayed = BrokerConfig.builder("delayed")
                .host("localhost")
                .port(PROXY.getLocalPort())
                .username(main.username())
                .password(main.password())
                .build();
        plugin.setBrokers(Map.of("main", main, "delayed", delayed));
        plugin.setDefaultBroker("main");
        plugin.setSubscriptions(List.of(
                AmqpSubscription.builder("first")
                        .queue(QUEUES[0])
                        .startProcess("wait-task")
                        .build(),
                AmqpSubscription.builder("second")
                        .broker("delayed")
                        .queue(QUEUES[1])
                        .startProcess("wait-task")
                        .build(),
                AmqpSubscription.builder("third")
                        .queue(QUEUES[2])
                        .startProcess("wait-task")
                        .build()));
        return plugin;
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
        // the first consumer runs, the second is registered and blocked in its connect behind the proxy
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
