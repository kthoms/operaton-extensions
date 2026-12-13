/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connection;

import io.github.kthoms.operaton.connector.redis.delivery.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SslOptions;
import io.lettuce.core.SslVerifyMode;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.StringCodec;
import java.io.File;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One named Redis server. The client and the shared command connection are created on first use; the shared
 * connection is thread-safe (Lettuce multiplexes the commands of all threads over it) and reconnects by itself.
 * While the server is unreachable, commands fail at once with a {@link RedisOperationException} instead of queueing.
 *
 * <p>Blocking commands (the stream consumers' {@code XREADGROUP ... BLOCK}) must not use the shared connection:
 * {@link #openDedicated()} gives each consumer its own. Thread-safe.
 */
public final class RedisConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RedisConnection.class);

    private final RedisConnectionConfig config;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;
    private final boolean ownsDispatcher;
    private RedisClient client;
    private StatefulRedisConnection<String, String> shared;
    private boolean closed;

    /** A connection with its own {@link AfterCommitDispatcher} with the defaults, closed by {@link #close()}. */
    public RedisConnection(RedisConnectionConfig config, DeliveryFailureHandler failureHandler) {
        this(config, failureHandler, new AfterCommitDispatcher(), true);
    }

    /**
     * A connection that queues its after-commit commands on a dispatcher shared with other connections.
     *
     * @param dispatcher the sender threads of after-commit commands; <em>not</em> owned: the caller closes it, before
     *     it closes this connection (a queued command needs the open connection)
     */
    public RedisConnection(
            RedisConnectionConfig config, DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this(config, failureHandler, dispatcher, false);
    }

    private RedisConnection(
            RedisConnectionConfig config,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            boolean ownsDispatcher) {
        this.config = Objects.requireNonNull(config, "config");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.ownsDispatcher = ownsDispatcher;
    }

    public RedisConnectionConfig config() {
        return config;
    }

    public String name() {
        return config.name();
    }

    /** Handles failed after-commit {@code PUBLISH}/{@code XADD}/{@code UNLOCK} operations. */
    public DeliveryFailureHandler failureHandler() {
        return failureHandler;
    }

    /** The sender threads of after-commit {@code PUBLISH}/{@code XADD} commands. */
    public AfterCommitDispatcher dispatcher() {
        return dispatcher;
    }

    /**
     * Runs commands on the shared connection.
     *
     * @throws RedisOperationException when the server is unreachable, a command times out or is rejected
     */
    public <T> T execute(Function<RedisCommands<String, String>, T> work) {
        try {
            return work.apply(sharedConnection().sync());
        } catch (RedisException e) {
            throw wrap(e);
        }
    }

    /**
     * Opens a connection for the exclusive use of one thread, for blocking commands. The caller closes it.
     *
     * @throws RedisOperationException when the server is unreachable
     */
    public StatefulRedisConnection<String, String> openDedicated() {
        try {
            return client().connect(StringCodec.UTF8);
        } catch (RedisException e) {
            throw wrap(e);
        }
    }

    /** Converts a Lettuce failure; the message names the connection, never credentials. */
    public RedisOperationException wrap(RedisException e) {
        return new RedisOperationException("Redis connection %s: %s".formatted(config.describe(), e.getMessage()), e);
    }

    private synchronized StatefulRedisConnection<String, String> sharedConnection() {
        if (closed) {
            throw new RedisOperationException("Redis connection %s is closed".formatted(config.describe()), null);
        }
        if (shared == null || !shared.isOpen()) {
            shared = client().connect(StringCodec.UTF8);
        }
        return shared;
    }

    private synchronized RedisClient client() {
        if (closed) {
            throw new RedisOperationException("Redis connection %s is closed".formatted(config.describe()), null);
        }
        if (client == null) {
            RedisClient created = RedisClient.create(uri());
            created.setOptions(options());
            client = created;
        }
        return client;
    }

    private RedisURI uri() {
        RedisURI.Builder builder = RedisURI.Builder.redis(config.host(), config.port())
                .withDatabase(config.database())
                .withTimeout(config.commandTimeout())
                .withClientName("operaton-" + config.name());
        if (config.password() != null) {
            if (config.username() != null) {
                builder.withAuthentication(config.username(), config.password().toCharArray());
            } else {
                builder.withPassword(config.password().toCharArray());
            }
        }
        RedisURI uri = builder.build();
        if (config.tls().enabled()) {
            uri.setSsl(true);
            uri.setVerifyPeer(config.tls().verifyHostname() ? SslVerifyMode.FULL : SslVerifyMode.CA);
        }
        return uri;
    }

    private ClientOptions options() {
        ClientOptions.Builder options = ClientOptions.builder()
                .autoReconnect(true)
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(io.lettuce.core.SocketOptions.builder()
                        .connectTimeout(config.connectTimeout())
                        .build());
        RedisConnectionConfig.Tls tls = config.tls();
        if (tls.enabled()) {
            SslOptions.Builder ssl = SslOptions.builder().jdkSslProvider();
            if (tls.caCertificate() != null) {
                ssl.trustManager(file(tls.caCertificate(), "caCertificate"));
            } else if (tls.trustStore() != null) {
                ssl.truststore(file(tls.trustStore(), "trustStore"), tls.trustStorePassword());
            }
            if (tls.keyStore() != null) {
                ssl.keyStoreType(tls.storeType());
                char[] password = tls.keyStorePassword() == null
                        ? null
                        : tls.keyStorePassword().toCharArray();
                ssl.keystore(file(tls.keyStore(), "keyStore"), password);
            }
            options.sslOptions(ssl.build());
        }
        return options.build();
    }

    private File file(String path, String what) {
        File file = new File(path);
        if (!file.isFile()) {
            throw new IllegalStateException(
                    "Redis connection %s: TLS %s '%s' is not a readable file".formatted(config.describe(), what, path));
        }
        return file;
    }

    /**
     * Closes the shared connection and the client; later use fails. A dispatcher this connection owns is drained first
     * (at most its shutdown timeout; the rest is reported to the failure handler). Idempotent.
     */
    @Override
    public void close() {
        try {
            if (ownsDispatcher) {
                dispatcher.close();
            }
        } catch (RuntimeException | Error primary) {
            // the resources are released whatever the drain threw; a failure of that does not hide the first one
            try {
                closeConnectionAndClient();
            } catch (RuntimeException | Error secondary) {
                primary.addSuppressed(secondary);
            }
            throw primary;
        }
        closeConnectionAndClient();
    }

    private void closeConnectionAndClient() {
        StatefulRedisConnection<String, String> toClose;
        RedisClient clientToClose;
        synchronized (this) {
            closed = true;
            toClose = shared;
            clientToClose = client;
            shared = null;
            client = null;
        }
        try {
            if (toClose != null) {
                toClose.close();
            }
        } catch (RuntimeException e) {
            LOG.warn("Closing the Redis connection {} failed: {}", config.describe(), e.toString());
        }
        if (clientToClose != null) {
            clientToClose.shutdown(0, 2, TimeUnit.SECONDS);
        }
    }
}
