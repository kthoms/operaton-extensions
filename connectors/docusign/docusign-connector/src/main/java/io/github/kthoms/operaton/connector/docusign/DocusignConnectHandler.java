/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import io.github.kthoms.operaton.connector.docusign.internal.Json;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Receives DocuSign Connect deliveries (JSON): checks the HMAC signature over the raw body, then correlates an
 * {@code envelope-completed}, {@code envelope-declined} or {@code envelope-voided} event to the message {@code
 * <message-prefix>completed|declined|voided} of the process instances whose envelope-id variable equals the
 * envelope id (executions only: no message start event is ever triggered). Other events are acknowledged and
 * ignored.
 *
 * <p>Checks, in this order, each with its own status: body size (413), a signature header present (401), the HMAC of
 * the exact bytes against {@code X-DocuSign-Signature-1..n} for every configured key, compared in constant time
 * (403), JSON and envelope id (400), {@code generatedDateTime} inside the replay window (403). Nothing is parsed
 * before the signature is valid. A delivery for an envelope no waiting process instance holds is answered with 404 so
 * that DocuSign redelivers it, unless an instance with that envelope id ran already, which is a duplicate and answered
 * with 200. "Ran already" is read from the history (a historic variable instance): it needs history level {@code
 * activity} or higher and an instance that history cleanup has not removed; without it a late or duplicate event gets
 * 404 until {@code connect.tolerance} makes it a 403.
 *
 * <p>Thread-safe. Plain engines call {@link #handle(Map, byte[])} from their own servlet or router; the Spring Boot
 * starter does it.
 */
public final class DocusignConnectHandler {

    private static final Logger LOG = LoggerFactory.getLogger(DocusignConnectHandler.class);

    private static final Pattern SIGNATURE_HEADER = Pattern.compile("(?i)x-docusign-signature-(\\d{1,3})");
    private static final Pattern GUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Map<String, String> EVENTS =
            Map.of("envelope-completed", "completed", "envelope-declined", "declined", "envelope-voided", "voided");
    private static final int MAX_SIGNATURES = 100;

    /** The answer for the HTTP layer: a status and a JSON body without secrets. */
    public record Response(int status, String body) {}

    private final RuntimeService runtimeService;
    private final HistoryService historyService;
    private final List<byte[]> keys;
    private final Duration tolerance;
    private final int maxBodyBytes;
    private final String messagePrefix;
    private final String envelopeIdVariable;
    private final String statusVariable;
    private final Clock clock;

    /** Builds the handler for the validated configuration. */
    public DocusignConnectHandler(
            RuntimeService runtimeService, HistoryService historyService, DocusignConfig config, Clock clock) {
        this.runtimeService = Objects.requireNonNull(runtimeService, "runtimeService");
        this.historyService = Objects.requireNonNull(historyService, "historyService");
        this.clock = Objects.requireNonNull(clock, "clock");
        config.validate();
        List<byte[]> keyBytes = new ArrayList<>();
        for (String key : config.connectHmacKeys()) {
            keyBytes.add(key.getBytes(StandardCharsets.UTF_8));
        }
        if (keyBytes.isEmpty()) {
            throw new DocusignException(
                    "docusign: receiving Connect callbacks needs at least one HMAC key (connect.hmac-keys)");
        }
        this.keys = List.copyOf(keyBytes);
        this.tolerance = config.getConnectTolerance();
        this.maxBodyBytes = config.getConnectMaxBodyBytes();
        this.messagePrefix = config.getMessagePrefix();
        this.envelopeIdVariable = config.getEnvelopeIdVariable();
        this.statusVariable = config.getStatusVariable();
        // fail when the handler is built, not on the first callback: an event that cannot be correlated is lost
        executionsOnly(runtimeService.createMessageCorrelation(messagePrefix + "completed"));
    }

    /** The largest body the handler accepts, in bytes. */
    public int maxBodyBytes() {
        return maxBodyBytes;
    }

    /**
     * Handles one delivery.
     *
     * @param headers the request headers by name (case-insensitive match), each with all its values
     * @param body the raw request body, exactly as received
     * @return status and JSON body to answer with
     */
    public Response handle(Map<String, List<String>> headers, byte[] body) {
        if (body.length > maxBodyBytes) {
            return reply(413, "too_large", "the body exceeds " + maxBodyBytes + " bytes");
        }
        List<String> signatures = signatures(headers);
        if (signatures.isEmpty()) {
            return reply(401, "missing_signature", "header X-DocuSign-Signature-1 with the HMAC is required");
        }
        if (!signatureMatches(body, signatures)) {
            return reply(403, "invalid_signature", "no configured key produces a signature of the body");
        }
        Map<String, Object> event;
        String envelopeId;
        String name;
        Object generated;
        try {
            event = Json.readObject(new String(body, StandardCharsets.UTF_8));
            name = event.get("event") instanceof String s ? s : null;
            Object data = event.get("data");
            Object id = data instanceof Map<?, ?> m ? m.get("envelopeId") : null;
            envelopeId = id instanceof String s ? s : null;
            generated = event.get("generatedDateTime");
        } catch (DocusignException e) {
            return reply(400, "invalid_body", "the body is not a JSON object");
        }
        if (name == null) {
            return reply(400, "invalid_body", "the event has no 'event' name");
        }
        if (!tolerance.isZero()) {
            Instant at = parseTime(generated);
            if (at == null) {
                return reply(400, "invalid_body", "generatedDateTime is missing or not an ISO 8601 time");
            }
            long skew = Math.abs(Duration.between(at, clock.instant()).getSeconds());
            if (skew > tolerance.getSeconds()) {
                return reply(403, "stale_delivery", "generatedDateTime is outside the allowed window of " + tolerance);
            }
        }
        String status = EVENTS.get(name.toLowerCase(Locale.ROOT));
        if (status == null) {
            return reply(200, "ignored", "event '" + sanitise(name) + "' is not correlated");
        }
        if (envelopeId == null || !GUID.matcher(envelopeId).matches()) {
            return reply(400, "invalid_body", "data.envelopeId is missing or not a GUID");
        }
        return correlate(status, envelopeId, name);
    }

    private Response correlate(String status, String envelopeId, String event) {
        MessageCorrelationBuilder builder = runtimeService
                .createMessageCorrelation(messagePrefix + status)
                .processInstanceVariableEquals(envelopeIdVariable, envelopeId)
                .setVariable(statusVariable, status);
        executionsOnly(builder);
        List<MessageCorrelationResult> results = builder.correlateAllWithResult();
        if (!results.isEmpty()) {
            LOG.info(
                    "DocuSign {} of envelope {} correlated to {} execution(s)",
                    sanitise(event),
                    envelopeId,
                    results.size());
            return reply(200, "correlated", results.size() + " execution(s)");
        }
        boolean known = historyService
                        .createHistoricVariableInstanceQuery()
                        .variableValueEquals(envelopeIdVariable, envelopeId)
                        .count()
                > 0;
        if (known) {
            LOG.info(
                    "DocuSign {} of envelope {}: no execution waits any more (duplicate or not awaited)",
                    sanitise(event),
                    envelopeId);
            return reply(200, "duplicate", "no execution waits for this envelope any more");
        }
        LOG.warn("DocuSign {} of envelope {}: no process instance holds this envelope id", sanitise(event), envelopeId);
        return reply(404, "unknown_envelope", "no process instance waits for this envelope");
    }

    /** All signature header values, by number; header names match case-insensitively. */
    private static List<String> signatures(Map<String, List<String>> headers) {
        List<String> found = new ArrayList<>();
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            Matcher m = SIGNATURE_HEADER.matcher(header.getKey());
            if (m.matches() && header.getValue() != null) {
                for (String value : header.getValue()) {
                    if (value != null && !value.isBlank() && found.size() < MAX_SIGNATURES) {
                        found.add(value.trim());
                    }
                }
            }
        }
        return found;
    }

    /** Whether any key's HMAC equals any signature; every combination is computed, none short-circuits. */
    private boolean signatureMatches(byte[] body, List<String> signatures) {
        List<byte[]> given = new ArrayList<>();
        for (String signature : signatures) {
            try {
                given.add(Base64.getDecoder().decode(signature));
            } catch (IllegalArgumentException e) {
                // a signature that is not Base64 can never match; the others (or none) decide
                LOG.debug("a DocuSign signature header is not valid Base64");
            }
        }
        boolean match = false;
        for (byte[] key : keys) {
            byte[] expected = hmac(key, body);
            for (byte[] candidate : given) {
                match |= MessageDigest.isEqual(expected, candidate);
            }
        }
        return match;
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot compute HmacSHA256", e);
        }
    }

    private static Instant parseTime(Object value) {
        if (!(value instanceof String text)) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String sanitise(String value) {
        String clean = value.replaceAll("\\p{Cntrl}", "_");
        return clean.length() > 100 ? clean.substring(0, 100) : clean;
    }

    private static Response reply(int status, String result, String detail) {
        return new Response(status, Json.write(Map.of("result", result, "detail", detail)));
    }

    /**
     * Restricts a correlation to waiting executions, so that a Connect event never triggers a message start event.
     * {@code executionsOnly()} is not on the public builder interface; the engine's builder is the implementation class
     * (same approach as {@code connectors/sms}).
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which DocuSign Connect callbacks need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }
}
