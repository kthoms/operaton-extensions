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

/**
 * One MQTT connection (client identifier) to a broker, over MQTT 3.1.1 or 5. Thread-safe. Does not reconnect by
 * itself: the owner calls {@link #connect(boolean)} again when {@link #isConnected()} turned {@code false}.
 */
public interface MqttSession extends AutoCloseable {

    /**
     * Connects (blocking, bounded by the broker's {@code connectTimeout}) and starts a new {@link #epoch()}.
     *
     * @param cleanStart {@code true} to discard a session the broker kept for this client identifier
     * @throws MqttConnectionException when the connection cannot be opened
     */
    void connect(boolean cleanStart);

    /**
     * Subscribes and waits for the broker's answer. Received messages go to the session's message callback.
     *
     * @throws MqttConnectionException when the broker refuses the subscription (fatal) or does not answer
     */
    void subscribe(String topicFilter, QosLevel qos);

    boolean isConnected();

    /**
     * The generation of the connection, incremented by every successful {@link #connect(boolean)}. A message of an
     * older epoch cannot be acknowledged any more; the broker redelivers it when the session was kept.
     */
    long epoch();

    /**
     * Publishes and waits for the broker's acknowledgement (QoS 1: PUBACK, QoS 2: PUBCOMP), connecting first when the
     * session is not connected.
     *
     * @throws MqttDeliveryException when the connection fails or the broker refuses the message
     */
    void publish(OutboundMessage message);

    /** Disconnects but keeps the session usable: {@link #connect(boolean)} can open the connection again. Never throws. */
    void disconnect();

    /** Disconnects for good: later {@link #connect(boolean)} and {@link #publish} fail. Never throws. */
    @Override
    void close();
}
