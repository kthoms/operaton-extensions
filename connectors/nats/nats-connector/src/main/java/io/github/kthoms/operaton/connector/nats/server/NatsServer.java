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
package io.github.kthoms.operaton.connector.nats.server;

import io.github.kthoms.operaton.connector.nats.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.nats.publisher.NatsPublisher;
import io.nats.client.AuthenticationException;
import io.nats.client.Connection;
import io.nats.client.Nats;
import java.io.IOException;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One named NATS server: owns one shared {@link Connection} (opened on first use, reopened when it is closed) and the
 * {@link NatsPublisher}. A NATS connection is thread-safe and multiplexes every publisher, requester and consumer,
 * and the client library reconnects it by itself after an outage; the connection is only reopened here when it has
 * been closed for good. Connection settings (TLS, authentication, cluster URLs) are those of the
 * {@link ServerConfig}.
 *
 * <p>Closing is idempotent and final. Credentials are never logged.
 */
public final class NatsServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(NatsServer.class);

    private final ServerConfig config;
    private final NatsPublisher publisher;
    /** The dispatcher this server created itself and closes; {@code null} when the caller supplied one. */
    private final AfterCommitDispatcher ownedDispatcher;

    private Connection connection;
    private boolean closed;

    /**
     * A server with sender threads of its own for after-commit publishes, closed with the server.
     *
     * @param config the connection settings
     * @param failureHandler called when a publish after the engine commit fails
     */
    public NatsServer(ServerConfig config, DeliveryFailureHandler failureHandler) {
        this(config, failureHandler, new AfterCommitDispatcher(), true);
    }

    /**
     * A server that publishes after-commit messages on a shared dispatcher.
     *
     * @param config the connection settings
     * @param failureHandler called when a publish after the engine commit fails or cannot be queued
     * @param dispatcher the sender threads of after-commit publishes; not closed by this server (close it before the
     *     servers so that queued messages can still be sent)
     */
    public NatsServer(ServerConfig config, DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this(config, failureHandler, dispatcher, false);
    }

    private NatsServer(
            ServerConfig config,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            boolean ownsDispatcher) {
        this.config = Objects.requireNonNull(config, "config");
        this.ownedDispatcher = ownsDispatcher ? dispatcher : null;
        this.publisher = new NatsPublisher(this, Objects.requireNonNull(failureHandler, "failureHandler"), dispatcher);
    }

    public ServerConfig config() {
        return config;
    }

    public String name() {
        return config.name();
    }

    public NatsPublisher publisher() {
        return publisher;
    }

    /**
     * The shared connection, opened on the first call. It may be {@link Connection.Status#RECONNECTING} while the
     * server is down; callers check the status when they need a connected one.
     *
     * @throws NatsConnectionException when the server cannot be reached or rejects the credentials
     * @throws IllegalStateException when this server was closed
     */
    public Connection connection() {
        synchronized (this) {
            requireOpen();
            if (connection != null && connection.getStatus() != Connection.Status.CLOSED) {
                return connection;
            }
        }
        // connect without the lock: a connect to a half-dead server takes up to the connection timeout, and close()
        // must not wait for it
        Connection opened = open();
        synchronized (this) {
            if (!closed && (connection == null || connection.getStatus() == Connection.Status.CLOSED)) {
                connection = opened;
                return opened;
            }
            Connection winner = connection;
            closeSurplus(opened);
            requireOpen();
            return winner;
        }
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("NATS server " + config.describe() + " is closed");
        }
    }

    /** A concurrent connect opened a second connection, or the server was closed meanwhile: drop this one. */
    private void closeSurplus(Connection surplus) {
        try {
            surplus.close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.debug("Interrupted while closing a surplus connection to NATS server {}", config.describe());
        }
    }

    private Connection open() {
        try {
            Connection opened = Nats.connect(config.options());
            LOG.debug("Connected to NATS server {}", config.describe());
            return opened;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NatsConnectionException(
                    "Interrupted while connecting to NATS server %s".formatted(config.describe()), e, false);
        } catch (IOException | RuntimeException e) {
            throw new NatsConnectionException(
                    "Cannot connect to NATS server %s: %s"
                            .formatted(config.describe(), e.getClass().getSimpleName()),
                    e,
                    isAuthenticationFailure(e));
        }
    }

    /** Decided by the exception type the client library throws for a rejected login, never by its text. */
    private static boolean isAuthenticationFailure(Exception e) {
        return e instanceof AuthenticationException;
    }

    /**
     * Closes the connection; later use fails. A dispatcher this server created is drained first (bounded) so that
     * queued messages still have a connection.
     */
    @Override
    public void close() {
        try {
            if (ownedDispatcher != null) {
                ownedDispatcher.close();
            }
        } finally {
            closeConnection();
        }
    }

    private void closeConnection() {
        Connection toClose;
        synchronized (this) {
            closed = true;
            toClose = connection;
            connection = null;
        }
        if (toClose != null) {
            try {
                toClose.close();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOG.debug("Interrupted while closing the connection to NATS server {}", config.describe());
            }
        }
    }
}
