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

import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5ConnAckException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5DisconnectException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5MessageException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubAckException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubRecException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5SubAckException;
import java.util.Set;

/**
 * The one classifier of MQTT 5 failures: does a later attempt have a chance? Decided by the exception type and the
 * reason code, with one set of transient reason codes for CONNACK, PUBACK, PUBREC and SUBACK alike.
 *
 * <ul>
 *   <li>A server DISCONNECT (shutdown, busy, session taken over, quota ...) is never a refusal.
 *   <li>A reason code in {@link #TRANSIENT_REASONS} is transient wherever it appears.
 *   <li>Any other error code of a CONNACK, PUBACK, PUBREC or SUBACK (not authorized, bad credentials, invalid topic,
 *       payload format invalid ...) is a refusal: it repeats however often it is tried.
 *   <li>Everything that is not an answer of the broker (connection lost, timeout) is transient.
 * </ul>
 */
final class Mqtt5Failures {

    /** Reason codes (by name) that a later attempt can overcome. */
    static final Set<String> TRANSIENT_REASONS = Set.of(
            "UNSPECIFIED_ERROR",
            "IMPLEMENTATION_SPECIFIC_ERROR",
            "QUOTA_EXCEEDED",
            "SERVER_BUSY",
            "SERVER_UNAVAILABLE",
            "SERVER_SHUTTING_DOWN",
            "USE_ANOTHER_SERVER",
            "SERVER_MOVED",
            "CONNECTION_RATE_EXCEEDED",
            "KEEP_ALIVE_TIMEOUT",
            "SESSION_TAKEN_OVER",
            "PACKET_IDENTIFIER_IN_USE");

    private Mqtt5Failures() {}

    /** Whether the reason code (its enum name) is a refusal that retrying does not fix. */
    static boolean isRefusal(String reasonCodeName) {
        return !TRANSIENT_REASONS.contains(reasonCodeName);
    }

    static boolean isFatal(Throwable failure) {
        if (failure instanceof Mqtt5DisconnectException) {
            return false;
        }
        if (failure instanceof Mqtt5ConnAckException connAck) {
            return isRefusal(connAck.getMqttMessage().getReasonCode().name());
        }
        if (failure instanceof Mqtt5PubAckException pubAck) {
            return isRefusal(pubAck.getMqttMessage().getReasonCode().name());
        }
        if (failure instanceof Mqtt5PubRecException pubRec) {
            return isRefusal(pubRec.getMqttMessage().getReasonCode().name());
        }
        if (failure instanceof Mqtt5SubAckException subAck) {
            // refused when any requested subscription is refused for a lasting reason
            return subAck.getMqttMessage().getReasonCodes().stream()
                    .anyMatch(code -> code.getCode() >= 0x80 && isRefusal(code.name()));
        }
        // another answer of the broker (an unsubscribe, an authentication exchange): not expected, not retried
        return failure instanceof Mqtt5MessageException;
    }
}
