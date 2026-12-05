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
package io.github.kthoms.operaton.connector.mqtt.publisher;

/**
 * A message could not be published: the connection failed, the broker refused the message or did not acknowledge it in
 * time. After a failure the message may still have been delivered: delivery is at-least-once.
 */
public class MqttDeliveryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final boolean refused;

    public MqttDeliveryException(String message) {
        this(message, null, false);
    }

    public MqttDeliveryException(String message, Throwable cause) {
        this(message, cause, false);
    }

    /**
     * @param refused {@code true} when trying again cannot help: the broker refused the message (PUBACK or PUBREC with
     *     an error reason code), rejected the credentials, or the message is invalid; {@code false} for a lost
     *     connection, a timeout or another failure that may pass
     */
    public MqttDeliveryException(String message, Throwable cause, boolean refused) {
        super(message, cause);
        this.refused = refused;
    }

    /**
     * Whether the failure will repeat however often the publish is retried (a refusal by the broker, rejected
     * credentials, an invalid message), as opposed to a connection failure or a timeout that may pass.
     */
    public boolean isRefused() {
        return refused;
    }
}
