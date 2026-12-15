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
package io.github.kthoms.operaton.connector.jms;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;

/**
 * A TCP endpoint that accepts connections and never answers: a JMS client that connects to it blocks in its
 * handshake, which is what a send to a half-dead broker looks like.
 */
public final class StuckBroker implements AutoCloseable {

    private final ServerSocket server;
    private final List<Socket> accepted = new CopyOnWriteArrayList<>();

    public StuckBroker() {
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
                "stuck-broker");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public ActiveMQConnectionFactory factory() {
        return new ActiveMQConnectionFactory("tcp://localhost:" + server.getLocalPort());
    }

    public int port() {
        return server.getLocalPort();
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
