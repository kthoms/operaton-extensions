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

import io.github.kthoms.operaton.connector.mqtt.MqttVersion;
import io.github.kthoms.operaton.connector.mqtt.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttPublisher;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One MQTT broker: its settings, the publisher (one lazily opened connection, shared by every thread) and the factory
 * of the sessions the subscriptions use. Thread-safe.
 */
public final class MqttBroker implements AutoCloseable {

    private final BrokerConfig config;
    private final MqttPublisher publisher;
    private final MqttSession publishSession;
    /** The dispatcher this broker created itself and closes; {@code null} when the caller supplied one. */
    private final AfterCommitDispatcher ownedDispatcher;

    /** A broker with sender threads of its own for after-commit publishes, closed with the broker. */
    MqttBroker(BrokerConfig config, DeliveryFailureHandler failureHandler) {
        this(config, failureHandler, new AfterCommitDispatcher(), true);
    }

    /**
     * A broker that publishes after-commit messages on a shared dispatcher, which this broker does not close (close
     * it before the brokers so that queued messages can still be sent).
     */
    MqttBroker(BrokerConfig config, DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this(config, failureHandler, dispatcher, false);
    }

    private MqttBroker(
            BrokerConfig config,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            boolean ownsDispatcher) {
        this.ownedDispatcher = ownsDispatcher ? dispatcher : null;
        this.config = Objects.requireNonNull(config, "config");
        String publisherId =
                config.clientIdPrefix() + "-pub-" + UUID.randomUUID().toString().substring(0, 8);
        this.publishSession = newSession(publisherId, null, 0);
        this.publisher = new MqttPublisher(this, publishSession, failureHandler, dispatcher);
    }

    public String name() {
        return config.name();
    }

    public BrokerConfig config() {
        return config;
    }

    public MqttPublisher publisher() {
        return publisher;
    }

    /**
     * Creates a session that is not connected yet.
     *
     * @param clientId the client identifier; must be unique on the broker
     * @param onMessage receives the messages of the subscriptions made on the session; {@code null} for a session
     *     that only publishes
     */
    public MqttSession openSession(String clientId, Consumer<ReceivedMessage> onMessage) {
        return newSession(clientId, onMessage, 0);
    }

    /**
     * As {@link #openSession(String, Consumer)}, announcing a maximum packet size to the broker (MQTT 5 CONNECT): the
     * broker does not deliver a larger packet to this client. MQTT 3.1.1 has no such field and ignores it.
     *
     * @param maximumPacketSize the largest packet (fixed header, variable header, properties and payload) the client
     *     accepts, in bytes; 0 for no limit
     */
    public MqttSession openSession(String clientId, Consumer<ReceivedMessage> onMessage, long maximumPacketSize) {
        return newSession(clientId, onMessage, maximumPacketSize);
    }

    private MqttSession newSession(String clientId, Consumer<ReceivedMessage> onMessage, long maximumPacketSize) {
        return config.version() == MqttVersion.V5
                ? new V5Session(config, clientId, onMessage, maximumPacketSize)
                : new V3Session(config, clientId, onMessage);
    }

    /**
     * Disconnects the publisher. A dispatcher this broker created is drained first (bounded) so that queued messages
     * still have a connection. Sessions of subscriptions belong to their consumers.
     */
    @Override
    public void close() {
        try {
            if (ownedDispatcher != null) {
                ownedDispatcher.close();
            }
        } finally {
            publishSession.close();
        }
    }
}
