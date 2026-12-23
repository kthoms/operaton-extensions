/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.inbound;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessConfig;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessException;
import io.github.kthoms.operaton.connector.whatsappbusiness.internal.Json;
import io.github.kthoms.operaton.connector.whatsappbusiness.internal.LongText;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles the requests Meta sends to the webhook of the WhatsApp Business app: the GET verification handshake and the
 * signed POST deliveries. Framework neutral; the Spring Boot starter exposes it as a servlet endpoint, any other web
 * layer calls {@link #verify} and {@link #receive}.
 *
 * <p>A delivery is checked before anything is parsed: its size, then the {@code X-Hub-Signature-256} HMAC-SHA256 over
 * the raw body with the app secret, compared in constant time. Each event of a signed delivery is then correlated to
 * waiting executions only ({@code executionsOnly}, no process is started): a customer message to the instances whose
 * contact variable equals the sender, with the message name {@code reply-message-name}; a status update of a sent message
 * to the instances whose message id variable equals the id, with {@code status-message-name}. A duplicate delivery of an
 * event is dropped.
 *
 * <p>The answer decides what Meta does: 200 means "delivered" (also for an event that cannot be handled for good, which
 * is logged at error level, so that Meta stops resending it); anything else makes Meta retry. A temporary engine problem
 * answers 503, any other failure 500. Thread-safe.
 */
public final class WhatsappWebhookHandler {

    /** The header that carries the signature: {@code sha256=<hex HMAC-SHA256 of the raw body>}. */
    public static final String SIGNATURE_HEADER = "X-Hub-Signature-256";

    /** The largest delivery body accepted. */
    public static final int MAX_BODY_BYTES = 3 * 1024 * 1024;

    /**
     * The answer to send.
     *
     * @param status the HTTP status
     * @param body a short plain-text body, free of secrets; for a successful handshake the challenge
     */
    public record Response(int status, String body) {}

    private static final Logger LOG = LoggerFactory.getLogger(WhatsappWebhookHandler.class);
    private static final int MAX_LOGGED = 200;
    private static final Pattern CHALLENGE = Pattern.compile("[A-Za-z0-9._~-]{1,256}");

    private final byte[] verifyToken;
    private final byte[] appSecret;
    private final String phoneNumberId;
    private final String replyMessageName;
    private final String statusMessageName;
    private final String contactVariable;
    private final String messageIdVariable;
    private final Duration maxEventAge;
    private final int stringVariableLimit;
    private final RuntimeService runtime;
    private final ProcessEngineConfigurationImpl engineConfiguration;
    private final SeenEvents seen;
    private final EventParser parser;

    /** Extracts the events of this account from a parsed delivery. */
    @FunctionalInterface
    interface EventParser {
        List<WhatsappEvent> parse(Map<String, Object> delivery, String phoneNumberId);
    }

    /**
     * @param config the validated settings; the app secret and the webhook verify token must be set
     * @param engine the engine whose waiting executions are correlated
     * @throws WhatsappBusinessException when the app secret or the verify token is missing, or the engine has no
     *     serializer for the JSON data format (Spin JSON)
     */
    public WhatsappWebhookHandler(WhatsappBusinessConfig config, ProcessEngine engine) {
        this(config, engine, WhatsappEvent::parse);
    }

    /** Takes the parser as a parameter so that a test can make it fail in a way no payload does. */
    WhatsappWebhookHandler(WhatsappBusinessConfig config, ProcessEngine engine, EventParser parser) {
        this.parser = parser;
        config.validate();
        if (!config.inboundConfigured()) {
            throw new WhatsappBusinessException(
                    "WhatsApp Business: the webhook needs app-secret and webhook-verify-token to be set");
        }
        this.verifyToken = config.getWebhookVerifyToken().getBytes(StandardCharsets.UTF_8);
        this.appSecret = config.getAppSecret().getBytes(StandardCharsets.UTF_8);
        this.phoneNumberId = config.getPhoneNumberId().strip();
        this.replyMessageName = config.getReplyMessageName();
        this.statusMessageName = config.getStatusMessageName();
        this.contactVariable = config.getContactVariable();
        this.messageIdVariable = config.getMessageIdVariable();
        this.maxEventAge = config.getMaxEventAge();
        this.stringVariableLimit = config.getStringVariableLimit();
        this.runtime = engine.getRuntimeService();
        this.engineConfiguration = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        // a customer's reply can be longer than any string variable; storing it needs the JSON serializer, and an
        // engine without one must not start with the webhook on and drop the first long reply later
        LongText.requireJsonSerializer(
                engineConfiguration,
                "The WhatsApp Business webhook (a customer's reply of up to 4096 characters is stored as a JSON value"
                        + " when it is longer than string-variable-limit)");
        this.seen = new SeenEvents(config.getRememberedEvents());
    }

    /**
     * Answers the verification request Meta sends when the webhook is configured: {@code GET ?hub.mode=subscribe&
     * hub.verify_token=...&hub.challenge=...}. The token is compared in constant time; on a match the challenge is
     * echoed.
     *
     * @param mode the value of {@code hub.mode}, {@code null} when absent
     * @param token the value of {@code hub.verify_token}, {@code null} when absent
     * @param challenge the value of {@code hub.challenge}, {@code null} when absent
     */
    public Response verify(String mode, String token, String challenge) {
        // compare first, then look at the rest: the answer must not tell which part was wrong
        boolean tokenMatches =
                token != null && MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), verifyToken);
        if (!tokenMatches || !"subscribe".equals(mode)) {
            LOG.warn("WhatsApp Business: webhook verification refused (wrong mode or verify token)");
            return new Response(403, "verification failed");
        }
        if (challenge == null || !CHALLENGE.matcher(challenge).matches()) {
            LOG.warn("WhatsApp Business: webhook verification refused (missing or unusual challenge)");
            return new Response(400, "invalid challenge");
        }
        return new Response(200, challenge);
    }

    /**
     * Handles one signed delivery. Never throws: every failure is a {@link Response}.
     *
     * @param signature the value of the {@value #SIGNATURE_HEADER} header, {@code null} when absent
     * @param body the raw request body, exactly as received
     */
    public Response receive(String signature, byte[] body) {
        if (body.length > MAX_BODY_BYTES) {
            LOG.warn("WhatsApp Business: webhook delivery of {} bytes refused (limit {})", body.length, MAX_BODY_BYTES);
            return new Response(413, "body too large");
        }
        if (!signatureMatches(signature, body)) {
            LOG.warn("WhatsApp Business: webhook delivery with a missing or wrong signature refused");
            return new Response(401, "invalid signature");
        }
        List<WhatsappEvent> events;
        try {
            events = parser.parse(Json.readObject(new String(body, StandardCharsets.UTF_8)), phoneNumberId);
        } catch (WhatsappBusinessException e) {
            LOG.warn("WhatsApp Business: signed webhook delivery refused: {}", cap(e.getMessage()));
            return new Response(400, "the body is not a WhatsApp Business notification");
        } catch (RuntimeException e) {
            // a delivery that cannot be parsed can never be handled: 400, not a 500 that Meta would retry
            LOG.warn(
                    "WhatsApp Business: signed webhook delivery refused, it could not be parsed: {}",
                    e.getClass().getSimpleName());
            return new Response(400, "the body is not a WhatsApp Business notification");
        }
        try {
            for (WhatsappEvent event : events) {
                handle(event);
            }
            return new Response(200, "EVENT_RECEIVED");
        } catch (RuntimeException e) {
            if (isTransient(e)) {
                LOG.warn(
                        "WhatsApp Business: webhook delivery could not be handled right now: {}",
                        e.getClass().getSimpleName());
                return new Response(503, "temporarily unavailable, retry");
            }
            LOG.error("WhatsApp Business: webhook delivery failed", e);
            return new Response(500, "delivery failed");
        }
    }

    private boolean signatureMatches(String signature, byte[] body) {
        if (signature == null || !signature.startsWith("sha256=")) {
            return false;
        }
        byte[] expected;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(appSecret, "HmacSHA256"));
            expected = HexFormat.of().formatHex(mac.doFinal(body)).getBytes(StandardCharsets.UTF_8);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("The JDK cannot compute HmacSHA256", e);
        }
        byte[] given = signature
                .substring("sha256=".length())
                .strip()
                .toLowerCase(Locale.ROOT)
                .getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, given);
    }

    private void handle(WhatsappEvent event) {
        // reserve first: of two concurrent deliveries of one event only one gets to correlate it
        if (!seen.reserve(event.eventId())) {
            LOG.debug("WhatsApp Business: duplicate delivery of event {} dropped", event.eventId());
            return;
        }
        boolean handled = false;
        try {
            if (stale(event)) {
                LOG.warn(
                        "WhatsApp Business: event {} is older than max-event-age {} and is ignored",
                        event.eventId(),
                        maxEventAge);
            } else {
                try {
                    if (event instanceof WhatsappEvent.Reply reply) {
                        correlate(replyMessageName, contactVariable, reply.from(), replyVariables(reply), event);
                    } else if (event instanceof WhatsappEvent.Status status) {
                        correlate(statusMessageName, messageIdVariable, status.id(), statusVariables(status), event);
                    }
                } catch (LongText.MissingSerializerException e) {
                    // can never succeed on a redelivery: acknowledged so that Meta stops resending, but loudly
                    LOG.error(
                            "WhatsApp Business: event {} cannot be stored and is dropped: {}",
                            event.eventId(),
                            e.getMessage(),
                            e);
                }
            }
            handled = true;
        } finally {
            if (!handled) {
                // the correlation failed: the answer is not 200, Meta redelivers, and the redelivery must be handled
                seen.release(event.eventId());
            }
        }
    }

    private boolean stale(WhatsappEvent event) {
        return !maxEventAge.isZero()
                && event.timestamp() > 0
                && Instant.now().getEpochSecond() - event.timestamp() > maxEventAge.toSeconds();
    }

    private Map<String, Object> replyVariables(WhatsappEvent.Reply reply) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("whatsappReplyType", text(reply.type()));
        put(variables, "whatsappReplyText", reply.text());
        put(variables, "whatsappReplyPayload", reply.payload());
        put(variables, "whatsappReplyMessageId", reply.id());
        put(variables, "whatsappReplyTo", reply.replyTo());
        if (reply.timestamp() > 0) {
            variables.put("whatsappReplyTimestamp", reply.timestamp());
        }
        return variables;
    }

    private Map<String, Object> statusVariables(WhatsappEvent.Status status) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("whatsappStatus", text(status.status()));
        put(variables, "whatsappStatusErrorCode", status.errorCode());
        put(variables, "whatsappStatusErrorTitle", status.errorTitle());
        if (status.timestamp() > 0) {
            variables.put("whatsappStatusTimestamp", status.timestamp());
        }
        return variables;
    }

    private void put(Map<String, Object> variables, String name, String value) {
        if (value != null) {
            variables.put(name, text(value));
        }
    }

    private Object text(String value) {
        return LongText.textValue(value, stringVariableLimit, engineConfiguration);
    }

    private void correlate(
            String message, String variable, String key, Map<String, Object> variables, WhatsappEvent event) {
        List<MessageCorrelationResult> results;
        try {
            results = executionsOnly(runtime.createMessageCorrelation(message))
                    .processInstanceVariableEquals(variable, key)
                    .setVariables(variables)
                    .correlateAllWithResult();
        } catch (MismatchingMessageCorrelationException e) {
            results = List.of();
        }
        if (results.isEmpty()) {
            LOG.info(
                    "WhatsApp Business: event {} matched no waiting execution of message '{}'",
                    event.eventId(),
                    message);
        } else {
            LOG.debug("WhatsApp Business: event {} correlated to {} execution(s)", event.eventId(), results.size());
        }
    }

    /**
     * Restricts the correlation to waiting executions: without it the engine would start a process through a message
     * start event of the same name when nothing waits. The public builder interface has no such switch; the
     * implementation class has it (this is the one place that depends on it). Fails loudly for any other builder.
     */
    private static MessageCorrelationBuilder executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException("The engine's message correlation builder is a "
                    + builder.getClass().getName() + ": only " + MessageCorrelationBuilderImpl.class.getName()
                    + " can be restricted to waiting executions, which WhatsApp events need");
        }
        return impl.executionsOnly();
    }

    /** A message for the log, cut so that a delivery's content never fills the log. */
    private static String cap(String message) {
        if (message == null) {
            return "";
        }
        return message.length() > MAX_LOGGED ? message.substring(0, MAX_LOGGED) + "..." : message;
    }

    private static boolean isTransient(RuntimeException e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof OptimisticLockingException) {
                return true;
            }
        }
        return false;
    }
}
