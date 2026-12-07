/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Shutdown, connection retries and the server's own copy of its configuration. */
class SshServerLifecycleTest {

    @BeforeAll
    static void container() {
        SshContainerSupport.ensureStarted();
    }

    @Test
    void aCallRacingWithCloseCannotStartTheStoppedClientAgain() throws Exception {
        SshServer server = new SshServer("test", SshContainerSupport.demo());
        assertThat(server.execute(SshCommand.of("true")).exitCode()).isZero();
        AtomicReference<Object> outcome = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                outcome.set(server.execute(SshCommand.of("echo ran")));
            } catch (RuntimeException e) {
                outcome.set(e);
            }
        });
        // SshServer starts its client and closes under its own lock: holding that lock parks the
        // caller right before the start, the close then happens in between
        synchronized (server) {
            caller.start();
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (caller.getState() != Thread.State.BLOCKED) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("the call never reached the client start; state " + caller.getState());
                }
                Thread.sleep(5);
            }
            server.close();
        }
        caller.join(Duration.ofSeconds(120).toMillis());

        assertThat(caller.isAlive()).as("the racing call finished").isFalse();
        assertThat(outcome.get())
                .isInstanceOfSatisfying(
                        SshConnectorException.class, e -> assertThat(e).hasMessage("SSH server 'test' is closed"));
    }

    @Test
    void laterChangesToTheRegisteredConfigurationHaveNoEffect() {
        SshServerConfig config = SshContainerSupport.demo();
        try (SshServerRegistry registry = new SshServerRegistry(Map.of("main", config), null)) {
            config.setHost("unreachable.invalid");
            config.setPort(1);
            config.setPassword("not-the-password");
            config.setHostKeyFingerprint(SshContainerSupport.foreignFingerprint());
            config.setMaxOutputBytes(1);

            SshCommandResult result = registry.server("main").execute(SshCommand.of("whoami"));

            assertThat(result.stdout()).isEqualTo(SshContainerSupport.USER + "\n");
        }
    }

    /** A configuration that looks its password up elsewhere, for example in a vault. */
    private static final class VaultConfig extends SshServerConfig {

        @Override
        public String getPassword() {
            return SshContainerSupport.PASSWORD;
        }
    }

    @Test
    void aSubclassThatOverridesAGetterIsHonoured() {
        SshServerConfig demo = SshContainerSupport.demo();
        VaultConfig config = new VaultConfig();
        config.setHost(demo.getHost());
        config.setPort(demo.getPort());
        config.setUsername(demo.getUsername());
        config.setHostKeyFingerprint(demo.getHostKeyFingerprint());
        config.setConnectTimeout(demo.getConnectTimeout());
        config.setAuthTimeout(demo.getAuthTimeout());

        try (SshServer server = new SshServer("vault", config)) {
            assertThat(server.settings().passwordAuthentication()).isTrue();
            assertThat(server.execute(SshCommand.of("whoami")).stdout()).isEqualTo(SshContainerSupport.USER + "\n");
        }
    }

    @Test
    void aCallThatIsRetryingStopsAtOnceWhenTheServerIsClosed() throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            AtomicInteger accepted = new AtomicInteger();
            Thread acceptor = new Thread(() -> {
                while (!socket.isClosed()) {
                    try (Socket connection = socket.accept()) {
                        accepted.incrementAndGet();
                    } catch (IOException e) {
                        return; // the socket is closed at the end of the test
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            SshServerConfig config = new SshServerConfig();
            config.setHost(socket.getInetAddress().getHostAddress());
            config.setPort(socket.getLocalPort());
            config.setUsername("u");
            config.setPassword("p");
            config.setHostKeyFingerprint(SshContainerSupport.foreignFingerprint());
            SshServer server = new SshServer("flaky", config);
            AtomicReference<Object> outcome = new AtomicReference<>();
            Thread caller = new Thread(() -> {
                try {
                    outcome.set(server.execute(SshCommand.of("true")));
                } catch (RuntimeException e) {
                    outcome.set(e);
                }
            });
            caller.start();
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (accepted.get() < 1) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("the first connection attempt never arrived");
                }
                Thread.sleep(5);
            }
            // the first attempt fails, the call waits 500 ms for the second: close in between
            server.close();
            caller.join(Duration.ofSeconds(60).toMillis());

            assertThat(caller.isAlive()).isFalse();
            assertThat(outcome.get())
                    .isInstanceOfSatisfying(
                            SshConnectorException.class, e -> assertThat(e).hasMessage("SSH server 'flaky' is closed"));
            assertThat(accepted.get()).as("no further attempt after close").isEqualTo(1);
        }
    }

    @Test
    void aTransportFailureIsRetriedExactlyThreeTimes() throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            AtomicInteger accepted = new AtomicInteger();
            AtomicReference<IOException> acceptFailure = new AtomicReference<>();
            Thread acceptor = new Thread(() -> {
                while (!socket.isClosed()) {
                    try (Socket connection = socket.accept()) {
                        // counted before the close, so the client sees the close only after the count
                        accepted.incrementAndGet();
                    } catch (IOException e) {
                        if (!socket.isClosed()) {
                            acceptFailure.set(e);
                        }
                        return;
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            SshServerConfig config = new SshServerConfig();
            config.setHost(socket.getInetAddress().getHostAddress());
            config.setPort(socket.getLocalPort());
            config.setUsername("u");
            config.setPassword("p");
            config.setHostKeyFingerprint(SshContainerSupport.foreignFingerprint());
            config.setConnectTimeout(Duration.ofSeconds(10));
            config.setAuthTimeout(Duration.ofSeconds(10));

            try (SshServer server = new SshServer("flaky", config)) {
                assertThatThrownBy(() -> server.execute(SshCommand.of("true")))
                        .isExactlyInstanceOf(SshConnectorException.class)
                        .hasMessageStartingWith("Cannot connect to SSH server 'flaky'");
            }

            assertThat(accepted.get()).as("connection attempts").isEqualTo(3);
            assertThat(acceptFailure.get()).isNull();
        }
    }
}
