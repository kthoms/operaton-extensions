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
package io.github.kthoms.operaton.connector.jms.consumer;

/** What to do with a message that can never be processed (undecodable, mapping fails, retries exhausted). */
public enum PoisonHandling {
    /**
     * Send a copy with {@code dlt*} properties to the dead-letter queue of the subscription and consume the
     * original, both in the one JMS transaction of the consumer: either the copy exists and the original is gone,
     * or neither happened and the message is redelivered.
     */
    DEAD_LETTER,
    /**
     * Roll the JMS transaction back, so the broker redelivers the message and, after the broker's own delivery
     * limit (Artemis {@code max-delivery-attempts}, ActiveMQ redelivery policy), dead-letters it as the broker is
     * configured to. A broker without such a limit redelivers it forever.
     */
    REJECT
}
