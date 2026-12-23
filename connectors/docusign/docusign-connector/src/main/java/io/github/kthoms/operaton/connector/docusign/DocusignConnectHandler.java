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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.VariableInstance;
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
 * before the signature is valid. When no execution waits for the envelope, the answer tells DocuSign whether to
 * redeliver:
 *
 * <ul>
 *   <li>a <b>running</b> process instance holds the envelope id but is not at the catch event yet (a user task, a
 *       reminder, an async continuation before the gateway): 404 and a WARN, so that DocuSign redelivers the event
 *       until the instance waits for it. When the instance already holds the event's status in the status variable,
 *       the event was correlated before and this is a duplicate: 200. When it waits at catch events for the other
 *       outcomes of the envelope only (for example {@code completed} but not {@code declined}), a redelivery cannot
 *       help: 200 {@code not_awaited} and a WARN;
 *   <li>only <b>ended</b> process instances held the envelope id: a late or duplicate event, 200. This is read from
 *       the history (a historic variable instance and its finished historic process instance): it needs history level
 *       {@code audit} or {@code full} and an instance that history cleanup has not removed;
 *   <li>no instance holds it: 404, DocuSign redelivers (an event that overtook the create task's commit). Without
 *       the history a late event of an ended instance is answered so too, until {@code connect.tolerance} makes it a
 *       403.
 * </ul>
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
    /** The clock skew allowed to a delivery dated in the future (a best guess). */
    static final Duration FUTURE_SKEW = Duration.ofMinutes(5);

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
        if (tolerance.isZero()) {
            LOG.warn("DocuSign Connect: the replay check is off (connect.allow-replay=true): a captured, validly signed"
                    + " delivery is accepted at any time");
        }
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
     * @return status and JSON body to answer with; 500 {@code engine_failure} (logged at ERROR) when the engine fails
     *     while it processes the event: the correlation's transaction is rolled back and DocuSign redelivers
     */
    public Response handle(Map<String, List<String>> headers, byte[] body) {
        try {
            return process(headers, body);
        } catch (RuntimeException e) {
            // an engine failure in the correlation (a failing synchronous step after the catch event, a database
            // error): nothing was committed, and DocuSign redelivers a delivery that was not answered with 200
            LOG.error(
                    "DocuSign Connect delivery answered 500: the engine failed while processing it, nothing was"
                            + " committed and DocuSign redelivers it. Mark the step after the Connect catch events"
                            + " operaton:asyncBefore=\"true\" so that it runs in its own job",
                    e);
            return reply(500, "engine_failure", "the engine failed while processing the event");
        }
    }

    private Response process(Map<String, List<String>> headers, byte[] body) {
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
            long age = Duration.between(at, clock.instant()).getSeconds();
            if (age > tolerance.getSeconds() || age < -FUTURE_SKEW.getSeconds()) {
                return reply(
                        403,
                        "stale_delivery",
                        "generatedDateTime is outside the allowed window of " + tolerance + " in the past and "
                                + FUTURE_SKEW + " in the future");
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
        List<String> running =
                runtimeService
                        .createProcessInstanceQuery()
                        .variableValueEquals(envelopeIdVariable, envelopeId)
                        .list()
                        .stream()
                        .map(ProcessInstance::getId)
                        .toList();
        if (!running.isEmpty()) {
            return runningButNotWaiting(status, envelopeId, event, running);
        }
        Set<String> holders = new HashSet<>();
        for (HistoricVariableInstance variable : historyService
                .createHistoricVariableInstanceQuery()
                .variableValueEquals(envelopeIdVariable, envelopeId)
                .list()) {
            holders.add(variable.getProcessInstanceId());
        }
        if (holders.isEmpty()) {
            LOG.warn(
                    "DocuSign {} of envelope {}: no process instance holds this envelope id; DocuSign redelivers it",
                    sanitise(event),
                    envelopeId);
            return reply(404, "unknown_envelope", "no process instance waits for this envelope");
        }
        long unfinished = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceIds(holders)
                .unfinished()
                .count();
        if (unfinished > 0) {
            // a running instance whose envelope id is not a process instance variable (a local variable of a scope):
            // it may still reach the catch event, so the event must not be acknowledged
            LOG.warn(
                    "DocuSign {} of envelope {}: {} running process instance(s) hold this envelope id below the process"
                            + " instance scope and none waits for it; answered 404 so that DocuSign redelivers it",
                    sanitise(event),
                    envelopeId,
                    unfinished);
            return reply(404, "not_waiting", "a running process instance holds this envelope but does not wait yet");
        }
        LOG.info(
                "DocuSign {} of envelope {}: the process instance(s) holding it have ended (late or duplicate event)",
                sanitise(event),
                envelopeId);
        return reply(200, "duplicate", "the process instances of this envelope have ended");
    }

    /**
     * Running instances hold the envelope id, none waits: a duplicate when every one of them already holds this status
     * (the event was correlated before), otherwise an event that came too early, answered 404 so DocuSign redelivers.
     */
    Response runningButNotWaiting(String status, String envelopeId, String event, List<String> running) {
        Set<String> correlated = new HashSet<>();
        for (VariableInstance variable : runtimeService
                .createVariableInstanceQuery()
                .processInstanceIdIn(running.toArray(String[]::new))
                .variableName(statusVariable)
                .list()) {
            if (variable.getProcessInstanceId().equals(variable.getExecutionId())
                    && status.equals(variable.getValue())) {
                correlated.add(variable.getProcessInstanceId());
            }
        }
        if (correlated.containsAll(running)) {
            LOG.info(
                    "DocuSign {} of envelope {}: already correlated to the running process instance(s) {} (duplicate)",
                    sanitise(event),
                    envelopeId,
                    running);
            return reply(200, "duplicate", "already correlated");
        }
        List<String> pending =
                running.stream().filter(id -> !correlated.contains(id)).toList();
        // The correlation above found no subscription for this status. One that exists now means the instance reached
        // the catch event after it (another node committed the job that moves the token): redeliver, never acknowledge.
        boolean arrivedMeanwhile = pending.stream().anyMatch(id -> waitsFor(id, status));
        if (!arrivedMeanwhile && pending.stream().allMatch(id -> waitsForAnotherOutcome(id, status))) {
            // at the catch events of this envelope, but the model awaits other outcomes only: a redelivery cannot help
            LOG.warn(
                    "DocuSign {} of envelope {}: the running process instance(s) {} wait for other DocuSign events of"
                            + " this envelope, not for '{}{}'; acknowledged without correlation",
                    sanitise(event),
                    envelopeId,
                    pending,
                    messagePrefix,
                    status);
            return reply(200, "not_awaited", "the process instances of this envelope do not await this event");
        }
        LOG.warn(
                "DocuSign {} of envelope {}: the running process instance(s) {} hold this envelope id but none waits at"
                        + " the catch event yet; answered 404 so that DocuSign redelivers it",
                sanitise(event),
                envelopeId,
                pending);
        return reply(404, "not_waiting", "a running process instance holds this envelope but does not wait yet");
    }

    /** Whether the process instance waits at a catch event for one of the Connect messages other than {@code status}. */
    private boolean waitsForAnotherOutcome(String processInstanceId, String status) {
        for (String outcome : EVENTS.values()) {
            if (!outcome.equals(status) && waitsFor(processInstanceId, outcome)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the process instance has a message subscription for the Connect message of this status. */
    private boolean waitsFor(String processInstanceId, String status) {
        return runtimeService
                        .createEventSubscriptionQuery()
                        .processInstanceId(processInstanceId)
                        .eventType("message")
                        .eventName(messagePrefix + status)
                        .count()
                > 0;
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

    /** Control characters replaced and cut to 100 characters: for text from outside in a message or a log line. */
    static String sanitise(String value) {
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
