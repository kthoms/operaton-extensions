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
import java.util.Map;

/**
 * A message the broker delivered, independent of the protocol version. For QoS 1 and 2 the acknowledgement is manual:
 * the library does not send PUBACK (PUBREC) before {@link #acknowledge()} is called.
 *
 * @param topic the topic the message was published to
 * @param payload the payload bytes
 * @param qos the quality of service of the delivery
 * @param retained whether the broker sent it as a retained message (a subscription's stored message)
 * @param contentType MQTT 5 content type, {@code null} when absent
 * @param correlationData MQTT 5 correlation data, {@code null} when absent
 * @param responseTopic MQTT 5 response topic, {@code null} when absent
 * @param userProperties MQTT 5 user properties (the last value wins for a repeated name)
 * @param epoch the connection generation the message arrived on, see {@link MqttSession#epoch()}
 * @param acknowledger sends the acknowledgement; {@code null} for QoS 0
 */
public record ReceivedMessage(
        String topic,
        byte[] payload,
        QosLevel qos,
        boolean retained,
        String contentType,
        byte[] correlationData,
        String responseTopic,
        Map<String, String> userProperties,
        long epoch,
        Runnable acknowledger) {

    /** Sends the acknowledgement of a QoS 1 or 2 message; does nothing for QoS 0. */
    public void acknowledge() {
        if (acknowledger != null) {
            acknowledger.run();
        }
    }
}
