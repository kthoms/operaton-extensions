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
package io.github.kthoms.operaton.connector.mqtt;

/** The MQTT quality of service of a message or a subscription. */
public enum QosLevel {
    /** At most once: fire and forget, no acknowledgement, a message can be lost. */
    AT_MOST_ONCE(0),
    /** At least once: acknowledged with PUBACK, a message can be delivered more than once. */
    AT_LEAST_ONCE(1),
    /** Exactly once on the wire (PUBREC, PUBREL, PUBCOMP); processing in the engine is still at-least-once. */
    EXACTLY_ONCE(2);

    private final int level;

    QosLevel(int level) {
        this.level = level;
    }

    /** The number 0, 1 or 2. */
    public int level() {
        return level;
    }

    /**
     * @throws IllegalArgumentException when the number is not 0, 1 or 2
     */
    public static QosLevel of(int level) {
        for (QosLevel qos : values()) {
            if (qos.level == level) {
                return qos;
            }
        }
        throw new IllegalArgumentException("MQTT: QoS must be 0, 1 or 2, got " + level);
    }
}
