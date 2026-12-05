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

import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsJetStreamMetaData;
import io.nats.client.impl.NatsMessage;

/** A message as the server delivers it to a JetStream consumer (acknowledgement reply subject), for unit tests. */
final class JetStreamTestMessage extends NatsMessage {

    /** Stream {@code S}, consumer {@code d}, delivery count 4, stream sequence 7. */
    private static final String ACK_REPLY = "$JS.ACK.S.d.4.7.7.1700000000000000000.0";

    JetStreamTestMessage(String subject, Headers headers, byte[] data) {
        super(subject, ACK_REPLY, headers, data);
    }

    @Override
    public boolean isJetStream() {
        return true;
    }

    @Override
    public NatsJetStreamMetaData metaData() {
        return new NatsJetStreamMetaData(this);
    }
}
