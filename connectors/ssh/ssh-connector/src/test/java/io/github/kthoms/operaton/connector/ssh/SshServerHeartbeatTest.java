/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A silent network partition against the real OpenSSH server: a TCP relay between the connector and the server
 * starts to swallow every packet without closing either connection, which is what a dropped route or a dead
 * firewall state looks like. Only the heartbeat can tell; without it the call ends at the command timeout.
 */
class SshServerHeartbeatTest {

    @BeforeAll
    static void container() {
        SshContainerSupport.ensureStarted();
    }

    /** Relays one TCP port to the SSH server; {@link #partition()} drops everything from then on, silently. */
    private static final class PartitionableRelay implements AutoCloseable {
        private final ServerSocket listener;
        private final AtomicBoolean partitioned = new AtomicBoolean();
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();

        PartitionableRelay() throws IOException {
            listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread acceptor = new Thread(this::acceptLoop, "ssh-test-relay");
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return listener.getLocalPort();
        }

        void partition() {
            partitioned.set(true);
        }

        private void acceptLoop() {
            while (!listener.isClosed()) {
                try {
                    Socket client = listener.accept();
                    Socket upstream;
                    try {
                        upstream = new Socket(SshContainerSupport.host(), SshContainerSupport.port());
                    } catch (IOException e) {
                        client.close();
                        throw e;
                    }
                    sockets.add(client);
                    sockets.add(upstream);
                    pump(client, upstream);
                    pump(upstream, client);
                } catch (IOException e) {
                    if (!listener.isClosed()) {
                        throw new IllegalStateException("the test relay failed", e);
                    }
                }
            }
        }

        private void pump(Socket from, Socket to) {
            Thread thread = new Thread(
                    () -> {
                        byte[] buffer = new byte[8192];
                        try (InputStream in = from.getInputStream();
                                OutputStream out = to.getOutputStream()) {
                            int read;
                            while ((read = in.read(buffer)) >= 0) {
                                if (!partitioned.get()) { // after the partition: read and discard, never close
                                    out.write(buffer, 0, read);
                                    out.flush();
                                }
                            }
                        } catch (IOException closed) {
                            // the other side or close() ended this direction; the assertions are on the client
                        }
                    },
                    "ssh-test-relay-pump");
            thread.setDaemon(true);
            thread.start();
        }

        @Override
        public void close() throws IOException {
            listener.close();
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }

    private static SshServerConfig through(PartitionableRelay relay, Duration commandTimeout, Duration heartbeat) {
        SshServerConfig config = SshContainerSupport.demo();
        config.setHost("127.0.0.1");
        config.setPort(relay.port());
        config.setCommandTimeout(commandTimeout);
        config.setHeartbeatInterval(heartbeat);
        config.setHeartbeatMaxMissed(2);
        return config;
    }

    /** Starts {@code sleep}, waits until it runs on the server, then cuts the network silently. */
    private static SshCommandResult runAndPartition(PartitionableRelay relay, SshServerConfig config, String sleep)
            throws Exception {
        try (SshServer server = new SshServer("test", config)) {
            Thread partitioner = new Thread(() -> {
                try {
                    long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                    while (SshContainerSupport.exec("sh", "-c", "pgrep -u demo -x -f '" + sleep + "' || true")
                            .isBlank()) {
                        if (System.nanoTime() > deadline) {
                            throw new IllegalStateException("the command never started on the server");
                        }
                        Thread.sleep(200);
                    }
                    relay.partition();
                } catch (IOException | InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
            partitioner.setDaemon(true);
            partitioner.start();
            return server.execute(new SshCommand(sleep, null, null, null));
        }
    }

    private static String uniqueSleep() {
        return "sleep " + ThreadLocalRandom.current().nextInt(100_000_000, 1_000_000_000);
    }

    @Test
    void aSilentPartitionIsDetectedByTheHeartbeatLongBeforeTheCommandTimeout() throws Exception {
        String sleep = uniqueSleep();
        try (PartitionableRelay relay = new PartitionableRelay()) {
            SshServerConfig config = through(relay, Duration.ofMinutes(5), Duration.ofSeconds(1));
            long started = System.nanoTime();

            assertThatThrownBy(() -> runAndPartition(relay, config, sleep))
                    .isInstanceOf(SshCommandFailedException.class)
                    .isNotInstanceOf(SshCommandTimeoutException.class)
                    .hasMessageContaining("connection to SSH server 'test'")
                    .hasMessageContaining("was lost")
                    .hasMessageContaining("2 keepalive requests");
            // 5 minutes of command timeout (plus a minute of transport timeout) were available
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(60));
        } finally {
            SshContainerSupport.exec("sh", "-c", "pkill -KILL -u demo -x -f '" + sleep + "' || true");
        }
    }

    @Test
    void withoutTheHeartbeatTheSamePartitionEndsOnlyAtTheCommandTimeout() throws Exception {
        String sleep = uniqueSleep();
        try (PartitionableRelay relay = new PartitionableRelay()) {
            SshServerConfig config = through(relay, Duration.ofSeconds(8), Duration.ZERO);

            assertThatThrownBy(() -> runAndPartition(relay, config, sleep))
                    .isInstanceOf(SshCommandTimeoutException.class);
        } finally {
            SshContainerSupport.exec("sh", "-c", "pkill -KILL -u demo -x -f '" + sleep + "' || true");
        }
    }

    @Test
    void aHealthyConnectionSurvivesManyHeartbeatsDuringASilentCommand() throws Exception {
        String sleep = "sleep 6";
        try (PartitionableRelay relay = new PartitionableRelay()) {
            SshServerConfig config = through(relay, Duration.ofMinutes(1), Duration.ofSeconds(1));
            try (SshServer server = new SshServer("test", config)) {
                SshCommandResult result = server.execute(new SshCommand(sleep + "; echo done", null, null, null));

                assertThat(result.exitCode()).isZero();
                assertThat(result.stdout()).contains("done");
            }
        }
    }
}
