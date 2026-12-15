/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.nats.consumer.NatsSubscription;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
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
    static final String[] STREAMS = streams();
    static final NatsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    /** Accepts connections and forwards them to the server only after {@link #PROCEED} was released. */
    private static ServerSocket delayedProxy() {
        try {
            ServerSocket server = new ServerSocket(0);
            URI target = URI.create(NatsTestServer.url());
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
        } catch (IOException e) {
            // the test is over or the client went away
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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

    private static String[] streams() {
        String[] names = new String[3];
        for (int i = 0; i < names.length; i++) {
            names[i] = NatsTestServer.createStream("stopstart" + i, "stopstart" + i + "." + NatsTestServer.unique("x"));
        }
        return names;
    }

    private static NatsSubscription subscription(String name, String server, int index) {
        return NatsSubscription.builder(name).server(server).stream(STREAMS[index])
                .durable("engine-" + name + "-" + NatsTestServer.unique("d"))
                .filterSubject(">")
                .onPoison(io.github.kthoms.operaton.connector.nats.consumer.PoisonHandling.TERMINATE)
                .startProcess("wait-task")
                .build();
    }

    private static NatsConnectorPlugin plugin() {
        NatsConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setServers(Map.of(
                "main",
                NatsTestServer.config("main"),
                "delayed",
                ServerConfig.builder("delayed")
                        .url("nats://localhost:" + PROXY.getLocalPort())
                        .connectionTimeout(Duration.ofSeconds(60))
                        .build()));
        plugin.setDefaultServer("main");
        plugin.setSubscriptions(List.of(
                subscription("first", "main", 0),
                subscription("second", "delayed", 1),
                subscription("third", "main", 2)));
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
        // the first consumer runs, the second is registered and blocked in its connection behind the proxy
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
