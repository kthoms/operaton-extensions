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

import static org.assertj.core.api.Assertions.assertThat;

import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5DisconnectException;
import com.hivemq.client.mqtt.mqtt5.message.disconnect.Mqtt5Disconnect;
import com.hivemq.client.mqtt.mqtt5.message.disconnect.Mqtt5DisconnectReasonCode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** One classifier for CONNACK, PUBACK, PUBREC and SUBACK reason codes, and for a server DISCONNECT. */
class Mqtt5FailuresTest {

    @Test
    void transientReasonCodesAreNotRefusals() {
        for (String name : List.of(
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
                "PACKET_IDENTIFIER_IN_USE")) {
            assertThat(Mqtt5Failures.isRefusal(name)).as(name).isFalse();
        }
    }

    @Test
    void authorizationTopicAndPacketLevelCodesAreRefusals() {
        for (String name : List.of(
                "NOT_AUTHORIZED",
                "BAD_USER_NAME_OR_PASSWORD",
                "BANNED",
                "BAD_AUTHENTICATION_METHOD",
                "CLIENT_IDENTIFIER_NOT_VALID",
                "TOPIC_NAME_INVALID",
                "TOPIC_FILTER_INVALID",
                "PAYLOAD_FORMAT_INVALID",
                "PACKET_TOO_LARGE",
                "RETAIN_NOT_SUPPORTED",
                "QOS_NOT_SUPPORTED",
                "WILDCARD_SUBSCRIPTIONS_NOT_SUPPORTED",
                "SHARED_SUBSCRIPTIONS_NOT_SUPPORTED",
                "UNSUPPORTED_PROTOCOL_VERSION",
                "MALFORMED_PACKET",
                "PROTOCOL_ERROR")) {
            assertThat(Mqtt5Failures.isRefusal(name)).as(name).isTrue();
        }
    }

    @Test
    void aServerDisconnectIsNeverAFailureThatRetryingCannotFix() {
        // the builder accepts only the codes a client may set (which includes SERVER_SHUTTING_DOWN's siblings such as
        // NORMAL_DISCONNECTION and UNSPECIFIED_ERROR); the classifier looks at the type, so any code gives false
        for (Mqtt5DisconnectReasonCode code : Mqtt5DisconnectReasonCode.values()) {
            if (!code.canBeSetByUser()) {
                continue;
            }
            Mqtt5Disconnect disconnect =
                    Mqtt5Disconnect.builder().reasonCode(code).build();
            assertThat(Mqtt5Failures.isFatal(new Mqtt5DisconnectException(disconnect, "server disconnect")))
                    .as(code.name())
                    .isFalse();
        }
    }

    @Test
    void anythingThatIsNotAnAnswerOfTheBrokerIsTransient() {
        assertThat(Mqtt5Failures.isFatal(new java.io.IOException("connection reset")))
                .isFalse();
        assertThat(Mqtt5Failures.isFatal(new java.util.concurrent.TimeoutException()))
                .isFalse();
    }
}
