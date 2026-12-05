/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A TCP proxy in front of the emulator. While {@link #hold} is set nothing is forwarded to the emulator, so a request
 * stays in flight; the answers of the emulator are always forwarded.
 */
public final class HoldingProxy implements AutoCloseable {

    public final AtomicBoolean hold = new AtomicBoolean();
    private final ServerSocket server;

    public HoldingProxy() throws IOException {
        server = new ServerSocket(0);
        String[] target = EmulatorSupport.endpoint().split(":");
        Thread acceptor = new Thread(
                () -> {
                    while (!server.isClosed()) {
                        try {
                            Socket client = server.accept();
                            Thread forward = new Thread(
                                    () -> forward(client, target[0], Integer.parseInt(target[1])), "proxy-conn");
                            forward.setDaemon(true);
                            forward.start();
                        } catch (IOException e) {
                            return;
                        }
                    }
                },
                "holding-proxy");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public int port() {
        return server.getLocalPort();
    }

    /** A connection configuration that goes through this proxy to the emulator. */
    public GcpConnectionConfig connectionConfig(int maxQueuedMessagesPerKey) {
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost("localhost:" + port());
        config.setProjectId(EmulatorSupport.PROJECT);
        config.setPublishTimeout(Duration.ofSeconds(10));
        config.setMaxQueuedMessagesPerKey(maxQueuedMessagesPerKey);
        return config;
    }

    private void forward(Socket client, String host, int port) {
        try {
            Socket upstream = new Socket(host, port);
            Thread back = new Thread(() -> pump(upstream, client, false), "proxy-back");
            back.setDaemon(true);
            back.start();
            pump(client, upstream, true);
        } catch (IOException e) {
            // the test is over
        }
    }

    private void pump(Socket from, Socket to, boolean holdable) {
        byte[] buffer = new byte[8192];
        try (InputStream in = from.getInputStream();
                OutputStream out = to.getOutputStream()) {
            int n;
            while ((n = in.read(buffer)) > 0) {
                while (holdable && hold.get()) {
                    Thread.sleep(5);
                }
                out.write(buffer, 0, n);
                out.flush();
            }
        } catch (IOException | InterruptedException e) {
            // closed by the other side
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
