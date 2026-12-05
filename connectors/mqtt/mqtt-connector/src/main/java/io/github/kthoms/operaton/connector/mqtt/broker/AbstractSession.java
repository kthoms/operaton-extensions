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
package io.github.kthoms.operaton.connector.mqtt.broker;

import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What the MQTT 3.1.1 and MQTT 5 sessions share: the waiting, the error mapping, the epoch. */
abstract class AbstractSession implements MqttSession {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractSession.class);

    final BrokerConfig config;
    final String clientId;
    final Consumer<ReceivedMessage> onMessage;
    private final AtomicLong epoch = new AtomicLong();
    private final Object connectLock = new Object();
    private final ExecutorService callbackExecutor;
    private volatile boolean closed;

    AbstractSession(BrokerConfig config, String clientId, Consumer<ReceivedMessage> onMessage) {
        this.config = config;
        this.clientId = clientId;
        this.onMessage = onMessage;
        // Received messages are delivered on a thread of this session alone. The client library's default is its
        // application scheduler, shared by every client of the JVM and also completing every publish acknowledgement:
        // an owner that blocks in the callback (a full queue) must never park a thread of that shared scheduler.
        this.callbackExecutor = onMessage == null
                ? null
                : Executors.newSingleThreadExecutor(runnable -> {
                    Thread thread = new Thread(runnable, "mqtt-callback-" + clientId);
                    thread.setDaemon(true);
                    return thread;
                });
    }

    /** The executor that runs the message callback of this session; {@code null} for a session that only publishes. */
    final ExecutorService callbackExecutor() {
        return callbackExecutor;
    }

    abstract CompletableFuture<?> doConnect(boolean cleanStart);

    abstract CompletableFuture<?> doSubscribe(String topicFilter, QosLevel qos);

    abstract CompletableFuture<?> doPublish(OutboundMessage message);

    abstract CompletableFuture<?> doDisconnect();

    /** Whether a failed CONNECT or SUBSCRIBE will fail again however often it is retried. */
    abstract boolean isFatal(Throwable failure);

    /** The message of a failure as the user should read it, never an unrelated payload. */
    abstract String describe(Throwable failure);

    /** Passes a received message on to the owner; the epoch is that of the connection it arrived on. */
    final Consumer<ReceivedMessage> sink() {
        return message -> {
            if (onMessage != null) {
                onMessage.accept(message);
            }
        };
    }

    /** A replaced client is told to disconnect; a failure (it never connected, it is gone) does not matter. */
    final void discard(CompletableFuture<?> disconnect) {
        disconnect.whenComplete((ok, failure) -> {
            if (failure != null) {
                LOG.debug("Disconnecting the replaced MQTT client '{}': {}", clientId, failure.toString());
            }
        });
    }

    final long currentEpoch() {
        return epoch.get();
    }

    @Override
    public final long epoch() {
        return epoch.get();
    }

    @Override
    public final void connect(boolean cleanStart) {
        synchronized (connectLock) {
            if (closed) {
                throw new MqttConnectionException(
                        "MQTT client '%s' of broker %s is closed".formatted(clientId, config.describe()), null, true);
            }
            if (isConnected()) {
                return;
            }
            // the new epoch is visible before the first message of the new connection can arrive
            epoch.incrementAndGet();
            try {
                await(doConnect(cleanStart), config.connectTimeout(), "connect");
            } catch (MqttConnectionException e) {
                closeQuietly();
                throw e;
            }
        }
    }

    @Override
    public final void subscribe(String topicFilter, QosLevel qos) {
        await(doSubscribe(topicFilter, qos), config.connectTimeout(), "subscribe to '" + topicFilter + "'");
    }

    @Override
    public final void publish(OutboundMessage message) {
        if (closed) {
            throw new MqttDeliveryException(
                    "Publishing to topic '%s' failed: the MQTT client '%s' of broker %s is closed"
                            .formatted(message.topic(), clientId, config.describe()),
                    null,
                    true);
        }
        try {
            if (!isConnected()) {
                connect(true);
            }
        } catch (MqttConnectionException e) {
            throw new MqttDeliveryException(
                    "Publishing to topic '%s' failed, cannot connect to MQTT broker %s: %s"
                            .formatted(message.topic(), config.describe(), e.getMessage()),
                    e,
                    e.isFatal());
        }
        if (closed) {
            throw new MqttDeliveryException(
                    "Publishing to topic '%s' failed: the MQTT client '%s' of broker %s is closed"
                            .formatted(message.topic(), clientId, config.describe()),
                    null,
                    true);
        }
        CompletableFuture<?> sent;
        try {
            sent = doPublish(message);
        } catch (RuntimeException e) {
            // the client library or the protocol version rejects the message before it is sent: sending it again
            // cannot help, and every caller sees one exception type
            throw new MqttDeliveryException(
                    "Publishing to topic '%s' on broker %s failed, the message is not valid: %s"
                            .formatted(message.topic(), config.describe(), e.getMessage()),
                    e,
                    true);
        }
        try {
            sent.get(config.publishTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new MqttDeliveryException(
                    "Publishing to topic '%s' on broker %s got no acknowledgement within %d ms (the message may still be delivered)"
                            .formatted(
                                    message.topic(),
                                    config.describe(),
                                    config.publishTimeout().toMillis()),
                    e);
        } catch (ExecutionException e) {
            throw new MqttDeliveryException(
                    "Publishing to topic '%s' on broker %s failed: %s"
                            .formatted(message.topic(), config.describe(), describe(e.getCause())),
                    e.getCause(),
                    isFatal(e.getCause()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MqttDeliveryException(
                    "Publishing to topic '%s' on broker %s was interrupted"
                            .formatted(message.topic(), config.describe()),
                    e);
        }
    }

    private void await(CompletableFuture<?> future, Duration timeout, String what) {
        try {
            future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new MqttConnectionException(
                    "MQTT broker %s: %s timed out after %d ms".formatted(config.describe(), what, timeout.toMillis()),
                    e,
                    false);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new MqttConnectionException(
                    "MQTT broker %s: %s failed: %s".formatted(config.describe(), what, describe(cause)),
                    cause,
                    isFatal(cause));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MqttConnectionException(
                    "MQTT broker %s: %s was interrupted".formatted(config.describe(), what), e, false);
        }
    }

    @Override
    public final void disconnect() {
        closeQuietly();
    }

    @Override
    public final void close() {
        // under the connect lock: a CONNECT in progress finishes first and is then disconnected, and none starts later
        synchronized (connectLock) {
            closed = true;
            closeQuietly();
        }
        if (callbackExecutor != null) {
            // a callback that waits for room in the owner's queue is released by the owner, see MqttProcessConsumer
            callbackExecutor.shutdown();
        }
    }

    private void closeQuietly() {
        try {
            doDisconnect().get(config.connectTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            // already disconnected, or the broker is gone: the connection is closed on our side either way
            LOG.debug("Disconnecting MQTT client '{}' from broker {}: {}", clientId, config.describe(), e.toString());
        }
    }
}
