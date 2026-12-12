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
package io.github.kthoms.operaton.connector.jms.connector;

import io.github.kthoms.operaton.connector.jms.DestinationType;
import io.github.kthoms.operaton.connector.jms.broker.JmsBroker;
import io.github.kthoms.operaton.connector.jms.broker.JmsBrokers;
import io.github.kthoms.operaton.connector.jms.internal.Values;
import io.github.kthoms.operaton.connector.jms.publisher.JmsPublisher;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.jms.publisher.ReplyMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Runs a {@code jms-request}: sends the message with a temporary reply queue and waits for the reply. The
 * parameters are those of {@link SendAction} except {@code replyTo}, {@code replyToType} and {@code deliveryMode}
 * (a request is always sent at once), plus {@code timeoutMs}, the time to wait for the reply (default 30000), and
 * {@code maxReplyBytes}, the largest text or bytes reply accepted (default 10 MiB).
 *
 * <p><b>Not transactional, not idempotent:</b> the request is sent immediately and is not recalled when the engine
 * transaction rolls back. Every retry of the job or inbound message that runs the request sends it again; make
 * the responder idempotent on the {@code correlationId} of the request. Stateless and thread-safe.
 */
public final class RequestAction {

    public static final String TIMEOUT_MS = "timeoutMs";

    public static final String MAX_REPLY_BYTES = "maxReplyBytes";

    /** Default time to wait for the reply. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    /** Parameters of {@code jms-request}, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            SendAction.BROKER,
            SendAction.DESTINATION,
            SendAction.DESTINATION_TYPE,
            SendAction.BODY,
            SendAction.MESSAGE_TYPE,
            SendAction.PROPERTIES,
            SendAction.CORRELATION_ID,
            SendAction.JMS_TYPE,
            SendAction.PERSISTENT,
            SendAction.PRIORITY,
            SendAction.TIME_TO_LIVE_MS,
            TIMEOUT_MS,
            MAX_REPLY_BYTES,
            SendAction.PROCESS_PROPERTIES,
            SendAction.TRACEPARENT,
            SendAction.TRACESTATE);

    private RequestAction() {}

    /**
     * What happened.
     *
     * @param broker the name of the broker
     * @param destination the destination name
     * @param destinationType the destination type
     * @param reply the reply
     */
    public record Outcome(String broker, String destination, DestinationType destinationType, ReplyMessage reply) {}

    /**
     * The largest text or bytes reply accepted: the parameter {@code maxReplyBytes}, default 10 MiB. A text reply
     * is measured in characters.
     *
     * @throws IllegalArgumentException when the parameter is not a positive number
     */
    public static long maxReplyBytes(Map<String, Object> parameters) {
        Long maxReplyBytes = SendAction.number(MAX_REPLY_BYTES, parameters.get(MAX_REPLY_BYTES));
        if (maxReplyBytes != null && maxReplyBytes <= 0) {
            throw new IllegalArgumentException(
                    "JMS request: parameter '%s' must be positive".formatted(MAX_REPLY_BYTES));
        }
        return maxReplyBytes == null ? JmsPublisher.DEFAULT_MAX_REPLY_BYTES : maxReplyBytes;
    }

    /**
     * Sends the request and waits for the reply.
     *
     * @throws IllegalArgumentException for a missing or malformed parameter or an unknown broker
     * @throws io.github.kthoms.operaton.connector.jms.publisher.JmsReplyTimeoutException when no reply arrived in time
     * @throws io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException when sending failed
     */
    public static Outcome execute(JmsBrokers brokers, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(brokers, "brokers");
        JmsBroker broker = brokers.get(Values.toText(parameters.get(SendAction.BROKER)));
        OutboundMessage message = SendAction.buildMessage(parameters, execution, false);
        Long timeoutMs = SendAction.number(TIMEOUT_MS, parameters.get(TIMEOUT_MS));
        if (timeoutMs != null && timeoutMs <= 0) {
            throw new IllegalArgumentException("JMS request: parameter '%s' must be positive".formatted(TIMEOUT_MS));
        }
        Duration timeout = timeoutMs == null ? DEFAULT_TIMEOUT : Duration.ofMillis(timeoutMs);
        ReplyMessage reply = broker.publisher().request(message, timeout, maxReplyBytes(parameters));
        return new Outcome(broker.name(), message.destination(), message.destinationType(), reply);
    }
}
