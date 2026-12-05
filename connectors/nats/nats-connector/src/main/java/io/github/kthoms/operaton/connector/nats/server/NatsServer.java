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
    private Connection connection;
    private boolean closed;

    /**
     * @param config the connection settings
     * @param failureHandler called when a publish after the engine commit fails
     */
    public NatsServer(ServerConfig config, DeliveryFailureHandler failureHandler) {
        this.config = Objects.requireNonNull(config, "config");
        this.publisher = new NatsPublisher(this, Objects.requireNonNull(failureHandler, "failureHandler"));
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
    public synchronized Connection connection() {
        if (closed) {
            throw new IllegalStateException("NATS server " + config.describe() + " is closed");
        }
        if (connection == null || connection.getStatus() == Connection.Status.CLOSED) {
            connection = open();
        }
        return connection;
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

    /** Closes the connection; later use fails. */
    @Override
    public void close() {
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
