/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.broker;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.Recoverable;
import com.rabbitmq.client.RecoveryListener;
import io.github.kthoms.operaton.connector.amqp.publisher.AmqpPublisher;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureHandler;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One named RabbitMQ broker: owns the connection (opened on first use, with automatic connection and topology
 * recovery), the publisher and the thread pool that runs the consumer callbacks.
 *
 * <p>Thread-safe: the connection is shared by all threads, channels are created per use. Closing is idempotent and
 * final. Credentials are never logged.
 */
public final class AmqpBroker implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AmqpBroker.class);
    private static final AtomicInteger THREAD_IDS = new AtomicInteger();

    private final BrokerConfig config;
    private final DeliveryFailureHandler failureHandler;
    private Connection connection;
    private ExecutorService callbackExecutor;
    private AmqpPublisher publisher;
    private boolean closed;

    /**
     * @param config the connection settings
     * @param failureHandler called when a publish after the engine commit fails
     */
    public AmqpBroker(BrokerConfig config, DeliveryFailureHandler failureHandler) {
        this.config = Objects.requireNonNull(config, "config");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
    }

    public BrokerConfig config() {
        return config;
    }

    public String name() {
        return config.name();
    }

    /**
     * The shared connection; opened on the first call.
     *
     * @throws AmqpConnectionException when the broker cannot be reached or rejects the credentials
     * @throws IllegalStateException when the broker was closed
     */
    public synchronized Connection connection() {
        if (closed) {
            throw new IllegalStateException("AMQP broker " + config.describe() + " is closed");
        }
        if (connection == null) {
            connection = connect();
        }
        return connection;
    }

    /**
     * Opens a new channel on the shared connection. The caller closes it; channels are not thread-safe.
     *
     * @throws AmqpConnectionException when the broker is unreachable, the connection is recovering or the channel
     *     limit is reached
     */
    public Channel openChannel() {
        Connection current = connection();
        try {
            Channel channel = current.createChannel();
            if (channel == null) {
                throw new AmqpConnectionException(
                        "AMQP broker %s: no channel available (channel limit reached)".formatted(config.describe()),
                        null);
            }
            return channel;
        } catch (IOException | RuntimeException e) {
            if (e instanceof AmqpConnectionException connectionException) {
                throw connectionException;
            }
            throw new AmqpConnectionException(
                    "AMQP broker %s: cannot open a channel (the connection is down or recovering): %s"
                            .formatted(config.describe(), e.getMessage()),
                    e);
        }
    }

    /** The publisher of this broker, created on first use. */
    public synchronized AmqpPublisher publisher() {
        if (closed) {
            throw new IllegalStateException("AMQP broker " + config.describe() + " is closed");
        }
        if (publisher == null) {
            publisher = new AmqpPublisher(this, failureHandler);
        }
        return publisher;
    }

    private Connection connect() {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(config.host());
        factory.setPort(config.port());
        factory.setVirtualHost(config.virtualHost());
        factory.setUsername(config.username());
        factory.setPassword(config.password());
        factory.setConnectionTimeout((int) config.connectionTimeout().toMillis());
        factory.setRequestedHeartbeat((int) config.requestedHeartbeat().toSeconds());
        factory.setAutomaticRecoveryEnabled(true);
        factory.setTopologyRecoveryEnabled(true);
        factory.setNetworkRecoveryInterval(config.recoveryInterval().toMillis());
        if (config.tls().enabled()) {
            factory.useSslProtocol(sslContext(config));
            if (config.tls().verifyHostname()) {
                factory.enableHostnameVerification();
            }
        }
        callbackExecutor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "operaton-amqp-" + config.name() + "-" + THREAD_IDS.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        try {
            Connection opened = factory.newConnection(callbackExecutor, "operaton-" + config.name());
            if (opened instanceof Recoverable recoverable) {
                recoverable.addRecoveryListener(new RecoveryListener() {
                    @Override
                    public void handleRecovery(Recoverable recoverable) {
                        LOG.info("AMQP broker {}: connection recovered", config.describe());
                    }

                    @Override
                    public void handleRecoveryStarted(Recoverable recoverable) {
                        LOG.warn("AMQP broker {}: connection lost, recovering", config.describe());
                    }
                });
            }
            LOG.info("AMQP broker {}: connected", config.describe());
            return opened;
        } catch (IOException | TimeoutException | RuntimeException e) {
            callbackExecutor.shutdownNow();
            callbackExecutor = null;
            throw new AmqpConnectionException(
                    "AMQP broker %s: cannot connect: %s".formatted(config.describe(), e.getMessage()), e);
        }
    }

    private static SSLContext sslContext(BrokerConfig config) {
        BrokerConfig.Tls tls = config.tls();
        try {
            TrustManager[] trustManagers = null;
            if (tls.trustStore() != null) {
                TrustManagerFactory factory =
                        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                factory.init(load(tls.trustStore(), tls.trustStorePassword(), tls.storeType()));
                trustManagers = factory.getTrustManagers();
            }
            KeyManager[] keyManagers = null;
            if (tls.keyStore() != null) {
                KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                char[] password = tls.keyStorePassword() == null
                        ? new char[0]
                        : tls.keyStorePassword().toCharArray();
                factory.init(load(tls.keyStore(), tls.keyStorePassword(), tls.storeType()), password);
                keyManagers = factory.getKeyManagers();
            }
            SSLContext context = SSLContext.getInstance(tls.protocol());
            context.init(keyManagers, trustManagers, null);
            return context;
        } catch (GeneralSecurityException | IOException e) {
            throw new AmqpConnectionException(
                    "AMQP broker %s: cannot set up TLS: %s".formatted(config.describe(), e.getMessage()), e);
        }
    }

    private static KeyStore load(String path, String password, String type)
            throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(type);
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            store.load(in, password == null ? null : password.toCharArray());
        }
        return store;
    }

    /** Closes the publisher's channels, the connection and the callback threads. Idempotent. */
    @Override
    public void close() {
        AmqpPublisher toClose;
        Connection toAbort;
        ExecutorService executor;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            toClose = publisher;
            toAbort = connection;
            executor = callbackExecutor;
            publisher = null;
            connection = null;
            callbackExecutor = null;
        }
        if (toClose != null) {
            toClose.close();
        }
        if (toAbort != null) {
            try {
                toAbort.close(5_000);
            } catch (IOException | RuntimeException e) {
                LOG.warn("AMQP broker {}: closing the connection failed: {}", config.describe(), e.toString());
            }
        }
        if (executor != null) {
            executor.shutdown();
        }
    }
}
