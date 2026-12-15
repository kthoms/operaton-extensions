/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A TCP proxy in front of the broker. While {@link #hold} is set nothing the client sends is forwarded, so a request
 * stays in flight (a subscribe that waits for its answer); the answers of the broker are always forwarded.
 */
public final class HoldingProxy implements AutoCloseable {

    public final AtomicBoolean hold = new AtomicBoolean();
    private final AtomicInteger accepted = new AtomicInteger();
    private final ServerSocket server;

    /** @param brokerServiceUrl the broker's {@code pulsar://host:port} URL */
    public HoldingProxy(String brokerServiceUrl) throws IOException {
        server = new ServerSocket(0);
        URI target = URI.create(brokerServiceUrl);
        Thread acceptor = new Thread(
                () -> {
                    while (!server.isClosed()) {
                        try {
                            Socket client = server.accept();
                            accepted.incrementAndGet();
                            Thread forward =
                                    new Thread(() -> forward(client, target.getHost(), target.getPort()), "proxy-conn");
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

    /** The service URL that goes through this proxy to the broker. */
    public String serviceUrl() {
        return "pulsar://localhost:" + server.getLocalPort();
    }

    /** How many client connections the proxy accepted. */
    public int connections() {
        return accepted.get();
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
        } catch (IOException e) {
            // closed by the other side
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
