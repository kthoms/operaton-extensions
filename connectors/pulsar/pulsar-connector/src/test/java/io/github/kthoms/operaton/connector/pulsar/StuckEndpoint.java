/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A TCP endpoint that accepts connections and never answers: a Pulsar client that connects to it waits for the
 * broker's CONNECTED answer, which is what a connect to a half-dead server looks like.
 */
public final class StuckEndpoint implements AutoCloseable {

    private final ServerSocket server;
    private final List<Socket> accepted = new CopyOnWriteArrayList<>();

    public StuckEndpoint() {
        try {
            server = new ServerSocket(0);
        } catch (IOException e) {
            throw new IllegalStateException("cannot open a port", e);
        }
        Thread acceptor = new Thread(
                () -> {
                    while (!server.isClosed()) {
                        try {
                            accepted.add(server.accept());
                        } catch (IOException e) {
                            return;
                        }
                    }
                },
                "stuck-endpoint");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public String url() {
        return "pulsar://localhost:" + server.getLocalPort();
    }

    /** How many connections the endpoint accepted (and holds without answering). */
    public int connections() {
        return accepted.size();
    }

    /** Closes the endpoint and every held connection: the blocked clients fail at once. */
    @Override
    public void close() {
        try {
            server.close();
            for (Socket socket : accepted) {
                socket.close();
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot close the stuck endpoint", e);
        }
    }
}
