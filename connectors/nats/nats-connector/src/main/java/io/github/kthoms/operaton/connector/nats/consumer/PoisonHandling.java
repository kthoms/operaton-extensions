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
package io.github.kthoms.operaton.connector.nats.consumer;

/** What to do with a message that can never be processed (undecodable, mapping fails, retries exhausted). */
public enum PoisonHandling {
    /**
     * Publish a copy with {@code Dlt-*} headers to the dead-letter subject of the subscription (through JetStream,
     * waiting for the stream's acknowledgement) and then acknowledge the original. The two steps are not atomic: a
     * failure in between redelivers the original and publishes the copy again; the copy carries a
     * {@code Nats-Msg-Id} derived from the original's stream sequence, so a stream with a duplicate window drops the
     * repeated copy.
     */
    DEAD_LETTER,
    /**
     * Terminate the message ({@code TERM}): the server never redelivers it and emits a max-deliveries style
     * advisory. The message stays in its stream (until the stream's retention removes it) but is lost to this
     * consumer.
     */
    TERMINATE,
    /**
     * Negatively acknowledge ({@code NAK}) with a delay, so the server redelivers the message and, after the
     * consumer's {@code maxDeliver}, stops delivering it. Without a {@code maxDeliver} limit the message is
     * redelivered forever.
     */
    REJECT
}
