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
package io.github.kthoms.operaton.connector.nats.publisher;

/**
 * What the server confirmed for a publish.
 *
 * @param jetStream whether the message went to JetStream and was acknowledged by a stream
 * @param stream the stream that stored the message, {@code null} for a core publish
 * @param sequence the sequence number in the stream, 0 for a core publish
 * @param duplicate {@code true} when JetStream dropped the message because its {@code messageId} was already seen
 *     within the stream's duplicate window
 */
public record PublishResult(boolean jetStream, String stream, long sequence, boolean duplicate) {

    /** A core publish: the server received the message, nobody confirms that a subscriber got it. */
    public static PublishResult core() {
        return new PublishResult(false, null, 0, false);
    }
}
