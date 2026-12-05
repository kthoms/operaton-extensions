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

import io.github.kthoms.operaton.connector.nats.internal.HeaderValues;
import io.nats.client.impl.Headers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A message to publish. Immutable except for the body array, which callers must not modify. Validated on
 * construction: an invalid message never reaches the server.
 *
 * @param subject the subject to publish to: dot-separated tokens, no wildcards, no whitespace
 * @param body the payload bytes; never {@code null}, may be empty
 * @param headers message headers (name to values); a name is a token without {@code :} or whitespace and does not
 *     start with {@code Nats-} (reserved for the server and the client library)
 * @param jetStream {@code true} to publish with JetStream and wait for the stream's acknowledgement, {@code false}
 *     for a core publish
 * @param stream with JetStream: the stream that must store the message (publish fails if another stream or none
 *     matches); {@code null} for any
 * @param messageId with JetStream: the {@code Nats-Msg-Id} the stream deduplicates on within its duplicate window;
 *     {@code null} for none
 * @param timeout how long to wait for the JetStream acknowledgement, or for the server to take a core message
 */
public record OutboundMessage(
        String subject,
        byte[] body,
        Map<String, List<String>> headers,
        boolean jetStream,
        String stream,
        String messageId,
        Duration timeout) {

    /** Default for {@link #timeout()}. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

    /** The largest {@code max_payload} a NATS server accepts (64 MiB); a larger body can never be published. */
    public static final long MAX_BODY_BYTES = 64L * 1024 * 1024;

    /** Largest total size of header names and values. */
    public static final int MAX_HEADER_BYTES = 64 * 1024;

    private static final Pattern SUBJECT = Pattern.compile("[^\\s.*>]+(\\.[^\\s.*>]+)*");
    private static final Pattern STREAM = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern HEADER_NAME = Pattern.compile("[\\x21-\\x7E&&[^:]]+");

    public OutboundMessage {
        checkSubject(subject);
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(timeout, "timeout");
        if (body.length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException(
                    "NATS publish: the body has %d bytes, more than the protocol limit of %d bytes"
                            .formatted(body.length, MAX_BODY_BYTES));
        }
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("NATS publish: the timeout must be positive");
        }
        if (stream != null && !STREAM.matcher(stream).matches()) {
            throw new IllegalArgumentException(
                    "NATS publish: the stream name is not valid (letters, digits, '_' and '-')");
        }
        if (!jetStream && (stream != null || messageId != null)) {
            throw new IllegalArgumentException(
                    "NATS publish: 'stream' and 'messageId' only apply to a JetStream publish (jetStream=true)");
        }
        if (messageId != null && messageId.isBlank()) {
            throw new IllegalArgumentException("NATS publish: the messageId must not be blank");
        }
        if (messageId != null) {
            HeaderValues.requireRepresentable("Nats-Msg-Id", messageId);
        }
        Map<String, List<String>> copy = new LinkedHashMap<>();
        headers.forEach((name, values) -> {
            checkHeaderName(name);
            if (values == null || values.isEmpty()) {
                throw new IllegalArgumentException("NATS publish: header '%s' has no value".formatted(name));
            }
            List<String> checked = new ArrayList<>();
            for (String value : values) {
                HeaderValues.requireRepresentable(name, value);
                checked.add(value);
            }
            copy.put(name, List.copyOf(checked));
        });
        long headerBytes = 0;
        for (Map.Entry<String, List<String>> entry : copy.entrySet()) {
            headerBytes += entry.getKey().length();
            for (String value : entry.getValue()) {
                headerBytes += value.length();
            }
        }
        if (headerBytes > MAX_HEADER_BYTES) {
            throw new IllegalArgumentException("NATS publish: the headers have %d bytes, more than the limit of %d"
                    .formatted(headerBytes, MAX_HEADER_BYTES));
        }
        headers = Collections.unmodifiableMap(copy);
    }

    /**
     * Checks a publish subject.
     *
     * @throws IllegalArgumentException when blank, with wildcards, whitespace or empty tokens, or a system subject:
     *     everything that starts with {@code $} ({@code $JS.API.*}, {@code $KV.*}, {@code $SYS.*}, ...) and the
     *     {@code _INBOX} reply subjects. A process must not administer JetStream, write a key-value bucket or spoof a
     *     reply through a subject name taken from process data. There is deliberately no opt-in: a deployment that
     *     needs one grants the engine's NATS user the account permissions it wants and uses a plain subject.
     */
    public static void checkSubject(String subject) {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("NATS publish: the subject must not be blank");
        }
        if (!SUBJECT.matcher(subject).matches()) {
            throw new IllegalArgumentException(
                    "NATS publish: the subject is not valid (dot-separated tokens, no wildcards '*' or '>', no whitespace, no empty token)");
        }
        if (subject.charAt(0) == '$' || subject.equals("_INBOX") || subject.startsWith("_INBOX.")) {
            throw new IllegalArgumentException(
                    "NATS publish: the subject is a system subject (starts with '$' or is an _INBOX reply subject), which is not allowed");
        }
    }

    /**
     * Checks a header name.
     *
     * @throws IllegalArgumentException when invalid or reserved
     */
    public static void checkHeaderName(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("NATS publish: header names must not be blank");
        }
        if (!HEADER_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "NATS publish: a header name is not valid (printable characters without ':' or whitespace)");
        }
        if (name.toLowerCase(Locale.ROOT).startsWith("nats-")) {
            throw new IllegalArgumentException(
                    "NATS publish: a header name uses the reserved 'Nats-' prefix (use the parameter messageId for Nats-Msg-Id)");
        }
    }

    /** The headers as the client library's type; {@code null} when there are none. */
    public Headers natsHeaders() {
        if (headers.isEmpty()) {
            return null;
        }
        Headers result = new Headers();
        headers.forEach((name, values) -> result.add(name, values));
        return result;
    }

    /** A builder; defaults: core publish, empty body, no headers, timeout {@link #DEFAULT_TIMEOUT}. */
    public static Builder builder(String subject) {
        return new Builder(subject);
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String subject;
        private byte[] body = new byte[0];
        private final Map<String, List<String>> headers = new LinkedHashMap<>();
        private boolean jetStream;
        private String stream;
        private String messageId;
        private Duration timeout = DEFAULT_TIMEOUT;

        private Builder(String subject) {
            this.subject = subject;
        }

        public Builder body(byte[] body) {
            this.body = body == null ? new byte[0] : body;
            return this;
        }

        public Builder text(String text) {
            this.body = text == null ? new byte[0] : text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return this;
        }

        public Builder header(String name, String value) {
            this.headers.computeIfAbsent(name, n -> new ArrayList<>()).add(value);
            return this;
        }

        public Builder headers(Map<String, List<String>> headers) {
            headers.forEach((name, values) ->
                    this.headers.computeIfAbsent(name, n -> new ArrayList<>()).addAll(values));
            return this;
        }

        /** Publish with JetStream and wait for the acknowledgement of a stream. */
        public Builder jetStream(boolean jetStream) {
            this.jetStream = jetStream;
            return this;
        }

        public Builder stream(String stream) {
            this.stream = stream;
            return this;
        }

        public Builder messageId(String messageId) {
            this.messageId = messageId;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public OutboundMessage build() {
            return new OutboundMessage(subject, body, headers, jetStream, stream, messageId, timeout);
        }
    }
}
