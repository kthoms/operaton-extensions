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
package io.github.kthoms.operaton.connector.nats.connector;

import io.github.kthoms.operaton.connector.nats.internal.Values;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.publisher.ReplyMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsServer;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Runs a {@code nats-request}: publishes the message with a reply inbox and waits for the reply. The parameters are
 * {@code server}, {@code subject}, {@code body}, {@code headers}, {@code processHeaders}, {@code traceparent} and
 * {@code tracestate} as for {@link PublishAction}, plus {@code timeoutMs}, the time to wait for the reply (default
 * 30000), and {@code replyFormat}, {@code TEXT} (default: the reply body must be UTF-8 text) or {@code BYTES}.
 *
 * <p><b>Not transactional, not idempotent:</b> the request is sent immediately and is not recalled when the engine
 * transaction rolls back. Every retry of the job or inbound message that runs the request sends it again; make the
 * responder idempotent. Stateless and thread-safe.
 */
public final class RequestAction {

    public static final String TIMEOUT_MS = "timeoutMs";

    public static final String REPLY_FORMAT = "replyFormat";

    /** Largest time to wait for the reply: the job thread and the database connection are held meanwhile. */
    public static final Duration MAX_TIMEOUT = Duration.ofMinutes(5);

    /** Default time to wait for the reply. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    /** Parameters of {@code nats-request}, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            PublishAction.SERVER,
            PublishAction.SUBJECT,
            PublishAction.BODY,
            PublishAction.HEADERS,
            TIMEOUT_MS,
            REPLY_FORMAT,
            PublishAction.PROCESS_HEADERS,
            PublishAction.TRACEPARENT,
            PublishAction.TRACESTATE);

    private RequestAction() {}

    /**
     * What happened.
     *
     * @param server the name of the server
     * @param subject the subject
     * @param reply the reply
     */
    public record Outcome(String server, String subject, ReplyMessage reply) {}

    /**
     * Sends the request and waits for the reply.
     *
     * @throws IllegalArgumentException for a missing or malformed parameter or an unknown server
     * @throws io.github.kthoms.operaton.connector.nats.publisher.NatsNoRespondersException when nobody listens
     * @throws io.github.kthoms.operaton.connector.nats.publisher.NatsReplyTimeoutException when no reply arrived in
     *     time
     * @throws io.github.kthoms.operaton.connector.nats.publisher.NatsDeliveryException when sending failed
     */
    public static Outcome execute(NatsServers servers, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(servers, "servers");
        NatsServer server = servers.get(Values.toText(parameters.get(PublishAction.SERVER)));
        String subject = Values.toText(parameters.get(PublishAction.SUBJECT));
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("NATS: parameter '%s' is required".formatted(PublishAction.SUBJECT));
        }
        OutboundMessage message =
                PublishAction.baseMessage(subject, parameters, execution).build();
        Long timeoutMs = PublishAction.number(TIMEOUT_MS, parameters.get(TIMEOUT_MS));
        if (timeoutMs != null && (timeoutMs <= 0 || timeoutMs > MAX_TIMEOUT.toMillis())) {
            throw new IllegalArgumentException("NATS request: parameter '%s' must be between 1 and %d"
                    .formatted(TIMEOUT_MS, MAX_TIMEOUT.toMillis()));
        }
        Duration timeout = timeoutMs == null ? DEFAULT_TIMEOUT : Duration.ofMillis(timeoutMs);
        ReplyMessage reply = server.publisher().request(message, timeout, textReply(parameters.get(REPLY_FORMAT)));
        return new Outcome(server.name(), message.subject(), reply);
    }

    private static boolean textReply(Object raw) {
        String text = Values.toText(raw);
        if (text == null || text.isBlank()) {
            return true;
        }
        return switch (text.trim().toUpperCase(Locale.ROOT)) {
            case "TEXT" -> true;
            case "BYTES" -> false;
            default ->
                throw new IllegalArgumentException(
                        "NATS request: parameter '%s' must be TEXT or BYTES".formatted(REPLY_FORMAT));
        };
    }
}
