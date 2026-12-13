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
package io.github.kthoms.operaton.connector.jms.broker;

import io.github.kthoms.operaton.connector.jms.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.jms.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.jms.publisher.JmsPublisher;
import jakarta.jms.ExceptionListener;
import jakarta.jms.InvalidClientIDRuntimeException;
import jakarta.jms.InvalidDestinationRuntimeException;
import jakarta.jms.InvalidSelectorRuntimeException;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSRuntimeException;
import jakarta.jms.JMSSecurityRuntimeException;
import jakarta.jms.MessageFormatRuntimeException;
import jakarta.jms.MessageNotWriteableRuntimeException;
import jakarta.jms.ResourceAllocationRuntimeException;
import jakarta.jms.TransactionInProgressRuntimeException;
import jakarta.jms.TransactionRolledBackRuntimeException;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One named broker: owns one shared connection (opened on first use, reopened after it failed) and the
 * {@link JmsPublisher}. Every send gets its own {@link JMSContext} (a session) on that connection, so the broker
 * object is thread-safe although JMS sessions are not. Inbound consumers do not share it: each opens a connection
 * of its own, so a failure of the shared connection never rolls back an inbound transaction. The connection is created through the application's
 * {@code ConnectionFactory}; connection pooling, failover and TLS are configured there.
 *
 * <p>Closing is idempotent and final. Credentials are never logged.
 */
public final class JmsBroker implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(JmsBroker.class);

    private final BrokerConfig config;
    private final JmsPublisher publisher;
    /** The dispatcher this broker created itself and closes; {@code null} when the caller supplied one. */
    private final AfterCommitDispatcher ownedDispatcher;
    /** Holds the connection; only used to {@code createContext} on it. */
    private JMSContext root;

    private boolean closed;

    /**
     * A broker with sender threads of its own for after-commit sends, closed with the broker.
     *
     * @param config the connection settings
     * @param failureHandler called when a publish after the engine commit fails
     */
    public JmsBroker(BrokerConfig config, DeliveryFailureHandler failureHandler) {
        this(config, failureHandler, new AfterCommitDispatcher(), true);
    }

    /**
     * A broker that sends after-commit messages on a shared dispatcher.
     *
     * @param config the connection settings
     * @param failureHandler called when a publish after the engine commit fails or cannot be queued
     * @param dispatcher the sender threads of after-commit sends; not closed by this broker (close it before the
     *     brokers so that queued messages can still be sent)
     */
    public JmsBroker(BrokerConfig config, DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this(config, failureHandler, dispatcher, false);
    }

    private JmsBroker(
            BrokerConfig config,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            boolean ownsDispatcher) {
        this.config = Objects.requireNonNull(config, "config");
        this.ownedDispatcher = ownsDispatcher ? dispatcher : null;
        this.publisher = new JmsPublisher(this, Objects.requireNonNull(failureHandler, "failureHandler"), dispatcher);
    }

    public BrokerConfig config() {
        return config;
    }

    public String name() {
        return config.name();
    }

    public JmsPublisher publisher() {
        return publisher;
    }

    /**
     * A session on the shared connection, together with the connection it belongs to. The shared connection serves
     * sends and requests only; consumers have connections of their own ({@link #openConsumerConnection}). The
     * caller closes the session. The connection is opened on the first call.
     *
     * @param sessionMode a {@link JMSContext} session mode, for example {@link JMSContext#AUTO_ACKNOWLEDGE}
     * @throws JmsConnectionException when the broker cannot be reached or rejects the credentials
     * @throws IllegalStateException when the broker was closed
     */
    public Session openSession(int sessionMode) {
        JMSContext shared = root();
        try {
            return new Session(shared.createContext(sessionMode), shared);
        } catch (JMSRuntimeException e) {
            invalidate(shared, e);
            throw new JmsConnectionException(
                    "Cannot open a JMS session on broker %s: %s".formatted(config.describe(), e.getMessage()), e);
        }
    }

    /**
     * A session and the shared connection it was created on; remembering the connection lets a failure invalidate
     * exactly that connection and not one that replaced it meanwhile.
     *
     * @param context the session, closed by {@link #close()}
     * @param connection the shared connection the session belongs to
     */
    public record Session(JMSContext context, JMSContext connection) implements AutoCloseable {
        @Override
        public void close() {
            context.close();
        }
    }

    /**
     * Opens a connection (with one transacted-capable session) that belongs to the caller alone and is not touched
     * by failures of the shared connection; the caller closes it. Used by the inbound consumers, so that a failed
     * send cannot roll back an inbound transaction.
     *
     * @param sessionMode a {@link JMSContext} session mode
     * @param exceptionListener told about an asynchronous failure of this connection
     * @throws JmsConnectionException when the broker cannot be reached, rejects the credentials, or the connection
     *     does not accept an exception listener
     */
    public JMSContext openConsumerConnection(int sessionMode, ExceptionListener exceptionListener) {
        JMSContext created = createConnection(sessionMode);
        try {
            created.setExceptionListener(exceptionListener);
        } catch (JMSRuntimeException e) {
            closeQuietly(created, e);
            throw listenerRejected(e);
        }
        return created;
    }

    private JMSContext createConnection(int sessionMode) {
        try {
            return config.username() == null
                    ? config.connectionFactory().createContext(sessionMode)
                    : config.connectionFactory().createContext(config.username(), config.password(), sessionMode);
        } catch (JMSRuntimeException e) {
            throw new JmsConnectionException(
                    "Cannot connect to JMS broker %s: %s".formatted(config.describe(), e.getMessage()), e);
        }
    }

    private JmsConnectionException listenerRejected(JMSRuntimeException e) {
        return new JmsConnectionException(
                "Cannot register the exception listener on broker %s: %s".formatted(config.describe(), e.getMessage()),
                e);
    }

    private synchronized JMSContext root() {
        if (closed) {
            throw new IllegalStateException("JMS broker " + config.describe() + " is closed");
        }
        if (root == null) {
            JMSContext created = createConnection(JMSContext.AUTO_ACKNOWLEDGE);
            try {
                created.setExceptionListener(failure -> {
                    LOG.warn(
                            "JMS connection of broker {} failed, it is reopened on the next use: {}",
                            config.describe(),
                            failure.toString());
                    invalidate(created, failure);
                });
            } catch (JMSRuntimeException e) {
                closeQuietly(created, e);
                throw listenerRejected(e);
            }
            root = created;
            LOG.debug("Connected to JMS broker {}", config.describe());
        }
        return root;
    }

    /**
     * Drops the shared connection after a failure so the next use opens a new one. Safe to call repeatedly and for
     * a connection that was already replaced.
     */
    private void invalidate(JMSContext failed, Throwable cause) {
        synchronized (this) {
            if (root != failed) {
                return;
            }
            root = null;
        }
        closeQuietly(failed, cause);
    }

    /**
     * Called by users of a {@link Session} when an operation failed with a JMS runtime exception: a failure that
     * points at the connection (not at the caller's input) makes the next use open a new connection. A no-op when
     * {@code connection} was already replaced.
     *
     * @param connection {@link Session#connection()} of the session that failed
     */
    public void connectionFailure(JMSContext connection, JMSRuntimeException failure) {
        if (isCallerError(failure)) {
            return;
        }
        invalidate(connection, failure);
    }

    /** Failures caused by the request itself; the connection is fine. */
    public static boolean isCallerError(JMSRuntimeException failure) {
        return failure instanceof InvalidDestinationRuntimeException
                || failure instanceof InvalidSelectorRuntimeException
                || failure instanceof MessageFormatRuntimeException
                || failure instanceof MessageNotWriteableRuntimeException
                || failure instanceof JMSSecurityRuntimeException
                || failure instanceof InvalidClientIDRuntimeException
                || failure instanceof ResourceAllocationRuntimeException
                || failure instanceof TransactionRolledBackRuntimeException
                || failure instanceof TransactionInProgressRuntimeException;
    }

    /** Failures that retrying will not fix: a consumer that hits one stops and reports it. */
    public static boolean isFatal(JMSRuntimeException failure) {
        return failure instanceof InvalidDestinationRuntimeException
                || failure instanceof InvalidSelectorRuntimeException
                || failure instanceof JMSSecurityRuntimeException
                || failure instanceof InvalidClientIDRuntimeException;
    }

    private static void closeQuietly(JMSContext context, Throwable cause) {
        try {
            context.close();
        } catch (JMSRuntimeException e) {
            LOG.debug("Closing a failed JMS connection ({}) failed: {}", cause.toString(), e.toString());
        }
    }

    /**
     * Closes the connection and the publisher; later use fails. A dispatcher this broker created is drained first
     * (bounded) so that queued messages still have a connection.
     */
    @Override
    public void close() {
        try {
            if (ownedDispatcher != null) {
                ownedDispatcher.close();
            }
        } catch (RuntimeException | Error primary) {
            // the resources are released whatever the drain threw; a failure of that does not hide the first one
            try {
                closeRoot();
            } catch (RuntimeException | Error secondary) {
                primary.addSuppressed(secondary);
            }
            throw primary;
        }
        closeRoot();
    }

    private void closeRoot() {
        JMSContext toClose;
        synchronized (this) {
            closed = true;
            toClose = root;
            root = null;
        }
        if (toClose != null) {
            closeQuietly(toClose, new IllegalStateException("broker closed"));
        }
    }
}
