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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.nats.internal.Values;
import java.util.Map;

/**
 * A decoded JetStream message, the input of the mappings. The body is UTF-8 text; header values are their text form
 * (several values of one header joined with a comma). The JSON body is parsed at most once, however many sources
 * read it. Not thread-safe (one message is handled by one thread).
 */
public final class InboundMessage {

    private final String subject;
    private final String stream;
    private final String consumer;
    private final long streamSequence;
    private final long consumerSequence;
    private final long deliveryCount;
    private final long timestamp;
    private final String messageId;
    private final Map<String, String> headers;
    private final String body;

    private JsonNode parsed;
    private int parses;

    public InboundMessage(
            String subject,
            String stream,
            String consumer,
            long streamSequence,
            long consumerSequence,
            long deliveryCount,
            long timestamp,
            String messageId,
            Map<String, String> headers,
            String body) {
        this.subject = subject;
        this.stream = stream;
        this.consumer = consumer;
        this.streamSequence = streamSequence;
        this.consumerSequence = consumerSequence;
        this.deliveryCount = deliveryCount;
        this.timestamp = timestamp;
        this.messageId = messageId;
        this.headers = Map.copyOf(headers);
        this.body = body;
    }

    public String subject() {
        return subject;
    }

    public String stream() {
        return stream;
    }

    public String consumer() {
        return consumer;
    }

    public long streamSequence() {
        return streamSequence;
    }

    public long consumerSequence() {
        return consumerSequence;
    }

    public long deliveryCount() {
        return deliveryCount;
    }

    public long timestamp() {
        return timestamp;
    }

    public String messageId() {
        return messageId;
    }

    public Map<String, String> headers() {
        return headers;
    }

    public String body() {
        return body;
    }

    public boolean redelivered() {
        return deliveryCount > 1;
    }

    /** The header as text; {@code null} when absent. */
    public String header(String name) {
        return headers.get(name);
    }

    /** {@code stream#sequence}, for log and error messages (never the payload or the subject). */
    public String describe() {
        return "%s#%d".formatted(stream, streamSequence);
    }

    /** How often the body was parsed as JSON: at most once. */
    int jsonParses() {
        return parses;
    }

    /**
     * The body parsed as JSON; parsed on the first call, the same tree afterwards. A body that is not JSON fails
     * every time it is asked for.
     *
     * @throws MappingException when the body is empty or not JSON
     */
    JsonNode json() {
        if (parsed != null) {
            return parsed;
        }
        if (body == null || body.isBlank()) {
            throw new MappingException("message %s has an empty body, not JSON".formatted(describe()));
        }
        try {
            parses++;
            JsonNode tree = Values.MAPPER.readTree(body);
            if (tree == null) {
                throw new MappingException("message %s: the body is empty, not JSON".formatted(describe()));
            }
            parsed = tree;
            return tree;
        } catch (JsonProcessingException e) {
            // no cause: Jackson's message quotes the offending text
            throw new MappingException(
                    "message %s: the body is not valid JSON (%s)".formatted(describe(), Values.describeJsonError(e)));
        }
    }
}
