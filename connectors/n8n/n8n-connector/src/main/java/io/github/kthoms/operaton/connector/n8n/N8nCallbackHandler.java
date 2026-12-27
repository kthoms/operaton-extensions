/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * The signature check follows connectors/webhook (HmacVerifier.java) of this repository: HMAC over the raw
 * bytes before any parse and a constant-time compare.
 *
 * Adapted from connectors/sms (SmsCallbackHandler.java, printable): request-derived text in a log line.
 */
package io.github.kthoms.operaton.connector.n8n;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The signed callback of an n8n workflow: starts a process or correlates a message with the n8n result.
 *
 * <h2>The request</h2>
 * A {@code POST} of at most {@value CallbackConfig#MAX_BODY_BYTES} bytes with two headers:
 * {@code X-Operaton-Timestamp} (seconds since the epoch) and {@code X-Operaton-Signature}, the
 * hexadecimal HMAC-SHA256 (optionally prefixed {@code sha256=}) with the shared secret over
 * {@code <timestamp>.<raw body>}. The signature is checked over the raw bytes before the body is
 * parsed, with a constant-time compare, and only a timestamp within {@code timestamp-tolerance} of the
 * server clock is accepted. A signature that was already accepted is answered {@code 200}
 * ({@code duplicate}) without doing anything again, so an n8n retry does not start or correlate twice.
 *
 * <h2>The body</h2>
 * A JSON object with exactly one of {@code messageName} (correlate; needs {@code businessKey} or {@code
 * processInstanceId}) and {@code processDefinitionKey} (start; {@code businessKey} optional), and
 * optional {@code variables}: scalars become typed variables, objects and arrays become their JSON text.
 * Only names in the allow-lists of {@link CallbackConfig} are accepted.
 *
 * <p>Thread-safe.
 */
public final class N8nCallbackHandler {

    private static final Logger LOG = LoggerFactory.getLogger(N8nCallbackHandler.class);

    /** The header with the timestamp in seconds since the epoch. */
    public static final String TIMESTAMP_HEADER = "X-Operaton-Timestamp";

    /** The header with the hexadecimal HMAC-SHA256 signature. */
    public static final String SIGNATURE_HEADER = "X-Operaton-Signature";

    private static final Pattern VARIABLE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    private static final Pattern IDENTIFIER = Pattern.compile("[^\\p{Cntrl}]{1,255}");
    private static final int MAX_VARIABLES = 100;
    private static final int MAX_LOGGED_LENGTH = 120;
    private static final String HMAC = "HmacSHA256";
    private static final int MAX_TIMESTAMP_DIGITS = 12;

    /** The answer to a callback. */
    public record Response(int status, String body) {}

    private final RuntimeService runtimeService;
    private final CallbackConfig config;
    private final Clock clock;
    private final byte[] key;
    private final Object ledger = new Object();
    // guarded by ledger: signature -> entry; insertion ordered
    private final Map<String, Seen> seen = new LinkedHashMap<>();
    private final int capacity;

    /** A signature that was claimed: running, or finished with effect. Guarded by {@code ledger}. */
    private static final class Seen {
        private final Instant sent;
        private boolean done;

        Seen(Instant sent) {
            this.sent = sent;
        }
    }

    private enum Claim {
        CLAIMED,
        DUPLICATE,
        IN_PROGRESS,
        FULL
    }

    /**
     * @param runtimeService the service that correlates and starts
     * @param config the callback configuration; validated here, so a bad configuration stops the startup
     * @throws N8nException for a missing or invalid configuration
     */
    public N8nCallbackHandler(RuntimeService runtimeService, CallbackConfig config) {
        this(runtimeService, config, Clock.systemUTC());
    }

    N8nCallbackHandler(RuntimeService runtimeService, CallbackConfig config, Clock clock) {
        if (runtimeService == null) {
            throw new N8nException("No RuntimeService given for the n8n callback handler");
        }
        if (config == null) {
            throw new N8nException("No n8n callback configuration: set callback.secret and the allow-lists");
        }
        CallbackConfig snapshot = config.copy();
        snapshot.validate();
        this.runtimeService = runtimeService;
        this.config = snapshot;
        this.clock = clock;
        this.key = snapshot.getSecret().getBytes(StandardCharsets.UTF_8);
        this.capacity = snapshot.getRememberedSignatures();
        // fail when the handler is built, not on the first callback: a callback that cannot be correlated is lost
        executionsOnly(runtimeService.createMessageCorrelation("n8n-startup-check"));
    }

    /**
     * Handles one callback.
     *
     * @param timestamp the value of {@value #TIMESTAMP_HEADER}, or {@code null}
     * @param signature the value of {@value #SIGNATURE_HEADER}, or {@code null}
     * @param body the raw request body
     * @return the status and the JSON body to answer with; never throws for a refused callback
     */
    public Response handle(String timestamp, String signature, byte[] body) {
        try {
            return process(timestamp, signature, body);
        } catch (CallbackRejectedException e) {
            LOG.warn("n8n callback refused: {} ({})", e.getCode(), printable(e.getMessage()));
            return new Response(e.getStatus(), "{\"result\":\"" + e.getCode() + "\"}");
        }
    }

    /** Request-derived text for a log line: control and line-separator characters replaced, length capped. */
    static String printable(String text) {
        if (text == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(Math.min(text.length(), MAX_LOGGED_LENGTH) + 3);
        for (int i = 0; i < text.length() && i < MAX_LOGGED_LENGTH; i++) {
            char c = text.charAt(i);
            int type = Character.getType(c);
            boolean unsafe = Character.isISOControl(c)
                    || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR;
            out.append(unsafe ? '?' : c);
        }
        if (text.length() > MAX_LOGGED_LENGTH) {
            out.append("...");
        }
        return out.toString();
    }

    private Response process(String timestamp, String signature, byte[] body) {
        if (body == null || body.length == 0) {
            throw new CallbackRejectedException(400, "malformed", "the callback has no body");
        }
        if (body.length > CallbackConfig.MAX_BODY_BYTES) {
            throw new CallbackRejectedException(
                    413, "too_large", "the callback body exceeds " + CallbackConfig.MAX_BODY_BYTES + " bytes");
        }
        long seconds = parseTimestamp(timestamp);
        String received = normalize(signature);
        byte[] expected = hmac(key, timestamp.trim(), body);
        byte[] given;
        try {
            given = HexFormat.of().parseHex(received);
        } catch (IllegalArgumentException e) {
            throw new CallbackRejectedException(401, "invalid_signature", "the signature is not hexadecimal");
        }
        if (!MessageDigest.isEqual(expected, given)) {
            throw new CallbackRejectedException(401, "invalid_signature", "the signature does not match");
        }
        // the signature is valid: the timestamp is now trustworthy
        Instant sent = Instant.ofEpochSecond(seconds);
        Duration skew = Duration.between(sent, clock.instant()).abs();
        if (skew.compareTo(config.getTimestampTolerance()) > 0) {
            throw new CallbackRejectedException(
                    401,
                    "stale_timestamp",
                    "the timestamp differs from the server clock by " + skew.toSeconds() + " s, more than "
                            + config.getTimestampTolerance());
        }
        String replayKey = HexFormat.of().formatHex(given);
        switch (claim(replayKey, sent)) {
            case DUPLICATE -> {
                LOG.info("n8n callback with an already accepted signature: nothing done again");
                return new Response(200, "{\"result\":\"duplicate\"}");
            }
            case IN_PROGRESS ->
                throw new CallbackRejectedException(
                        503,
                        "in_progress",
                        "the same callback is still being processed; send it again, as its outcome is not known yet");
            case FULL ->
                throw new CallbackRejectedException(
                        503,
                        "busy",
                        "the replay memory holds " + capacity
                                + " callbacks that are still inside the timestamp tolerance; send it again later");
            case CLAIMED -> {
                // continue below
            }
        }
        boolean taken = false;
        try {
            Response response = dispatch(parse(body));
            taken = true;
            return response;
        } finally {
            if (taken) {
                complete(replayKey);
            } else {
                // a callback that did not take effect may be sent again
                release(replayKey);
            }
        }
    }

    /**
     * Records the signature as running. An entry stays until its timestamp is outside the tolerance (after that
     * the signature is refused as stale anyway), so a captured callback cannot be replayed inside the window; when
     * the memory is full of such entries, new callbacks are refused (retryable) instead of an entry being evicted.
     */
    private Claim claim(String replayKey, Instant sent) {
        synchronized (ledger) {
            Seen known = seen.get(replayKey);
            if (known != null) {
                return known.done ? Claim.DUPLICATE : Claim.IN_PROGRESS;
            }
            if (seen.size() >= capacity) {
                Instant now = clock.instant();
                Duration tolerance = config.getTimestampTolerance();
                seen.values()
                        .removeIf(entry ->
                                entry.done && Duration.between(entry.sent, now).compareTo(tolerance) > 0);
                if (seen.size() >= capacity) {
                    return Claim.FULL;
                }
            }
            seen.put(replayKey, new Seen(sent));
            return Claim.CLAIMED;
        }
    }

    private void complete(String replayKey) {
        synchronized (ledger) {
            Seen entry = seen.get(replayKey);
            if (entry == null) {
                throw new IllegalStateException("the replay entry of a running callback vanished");
            }
            entry.done = true;
        }
    }

    private void release(String replayKey) {
        synchronized (ledger) {
            seen.remove(replayKey);
        }
    }

    private long parseTimestamp(String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            throw new CallbackRejectedException(
                    401, "missing_timestamp", "the " + TIMESTAMP_HEADER + " header is missing");
        }
        String text = timestamp.trim();
        if (text.length() > MAX_TIMESTAMP_DIGITS || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new CallbackRejectedException(
                    401, "invalid_timestamp", "the " + TIMESTAMP_HEADER + " header is not a number of seconds");
        }
        return Long.parseLong(text);
    }

    private static String normalize(String signature) {
        if (signature == null || signature.isBlank()) {
            throw new CallbackRejectedException(
                    401, "missing_signature", "the " + SIGNATURE_HEADER + " header is missing");
        }
        String text = signature.trim();
        if (text.regionMatches(true, 0, "sha256=", 0, 7)) {
            text = text.substring(7);
        }
        return text;
    }

    /** Computes the signature of a callback, for the sending side and for tests: hexadecimal HMAC-SHA256. */
    public static String signature(String secret, String timestamp, byte[] body) {
        return HexFormat.of().formatHex(hmac(secret.getBytes(StandardCharsets.UTF_8), timestamp, body));
    }

    private static byte[] hmac(byte[] key, String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            mac.update(body);
            return mac.doFinal();
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new N8nException("HMAC-SHA256 is not available", e);
        }
    }

    private Map<String, Object> parse(byte[] body) {
        String text;
        try {
            text = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new CallbackRejectedException(400, "malformed", "the body is not UTF-8");
        }
        try {
            return Json.readObject(text);
        } catch (N8nException e) {
            throw new CallbackRejectedException(400, "malformed", "the body is not a JSON object: " + e.getMessage());
        }
    }

    private Response dispatch(Map<String, Object> request) {
        String message = identifier(request, "messageName");
        String definition = identifier(request, "processDefinitionKey");
        String businessKey = identifier(request, "businessKey");
        String instanceId = identifier(request, "processInstanceId");
        if ((message == null) == (definition == null)) {
            throw new CallbackRejectedException(
                    400, "malformed", "exactly one of messageName and processDefinitionKey is required");
        }
        for (String name : request.keySet()) {
            if (!List.of("messageName", "processDefinitionKey", "businessKey", "processInstanceId", "variables")
                    .contains(name)) {
                throw new CallbackRejectedException(400, "malformed", "unknown field '" + name + "'");
            }
        }
        Map<String, Object> variables = variables(request.get("variables"));
        if (message != null) {
            if (!config.getAllowedMessages().contains(message)) {
                throw new CallbackRejectedException(403, "not_allowed", "the message '" + message + "' is not allowed");
            }
            if (businessKey == null && instanceId == null) {
                throw new CallbackRejectedException(
                        400, "malformed", "correlating a message needs businessKey or processInstanceId");
            }
            // executionsOnly: a correlation reaches waiting executions, never a message start event; starting a
            // process is the separate, allow-listed processDefinitionKey path
            var correlation = executionsOnly(runtimeService.createMessageCorrelation(message))
                    .setVariables(variables);
            if (businessKey != null) {
                correlation.processInstanceBusinessKey(businessKey);
            }
            if (instanceId != null) {
                correlation.processInstanceId(instanceId);
            }
            try {
                MessageCorrelationResult result = correlation.correlateWithResult();
                String id = result.getExecution() != null
                        ? result.getExecution().getProcessInstanceId()
                        : result.getProcessInstance() == null
                                ? null
                                : result.getProcessInstance().getId();
                return new Response(200, "{\"result\":\"correlated\",\"processInstanceId\":" + Json.write(id) + "}");
            } catch (MismatchingMessageCorrelationException e) {
                if (String.valueOf(e.getMessage()).startsWith("ENGINE-13031")) {
                    // several waiting executions match: sending it again cannot help
                    throw new CallbackRejectedException(
                            409,
                            "ambiguous",
                            "more than one process instance waits for the message '" + message
                                    + "' with these correlation keys");
                }
                // the process may not have reached the message event yet: n8n retries on 404
                throw new CallbackRejectedException(
                        404, "no_match", "no process instance waits for the message '" + message + "'");
            }
        }
        if (instanceId != null) {
            throw new CallbackRejectedException(400, "malformed", "processInstanceId only goes with messageName");
        }
        if (!config.getAllowedProcessDefinitions().contains(definition)) {
            throw new CallbackRejectedException(
                    403, "not_allowed", "the process definition '" + definition + "' is not allowed");
        }
        ProcessInstance started = runtimeService.startProcessInstanceByKey(definition, businessKey, variables);
        return new Response(200, "{\"result\":\"started\",\"processInstanceId\":" + Json.write(started.getId()) + "}");
    }

    private static String identifier(Map<String, Object> request, String name) {
        Object value = request.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text) || !IDENTIFIER.matcher(text).matches()) {
            throw new CallbackRejectedException(
                    400, "malformed", "'" + name + "' must be a text of 1 to 255 characters");
        }
        return text;
    }

    private Map<String, Object> variables(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value == null) {
            return result;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new CallbackRejectedException(400, "malformed", "'variables' must be an object");
        }
        if (map.size() > MAX_VARIABLES) {
            throw new CallbackRejectedException(
                    400, "malformed", "'variables' has more than " + MAX_VARIABLES + " entries");
        }
        for (Iterator<? extends Map.Entry<?, ?>> it = map.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<?, ?> entry = it.next();
            String name = String.valueOf(entry.getKey());
            if (!VARIABLE_NAME.matcher(name).matches()) {
                throw new CallbackRejectedException(400, "malformed", "the variable name '" + name + "' is invalid");
            }
            result.put(name, variableValue(name, entry.getValue()));
        }
        return result;
    }

    private Object variableValue(String name, Object value) {
        String text;
        if (value == null || value instanceof Boolean) {
            return value;
        } else if (value instanceof BigInteger integer) {
            if (integer.bitLength() > 63) {
                throw new CallbackRejectedException(
                        400, "malformed", "the variable '" + name + "' is a number out of range");
            }
            return integer.longValue();
        } else if (value instanceof BigDecimal decimal) {
            // stored as a Double: refuse a number a double cannot hold exactly as written, never round it silently
            double number = decimal.doubleValue();
            if (Double.isInfinite(number) || BigDecimal.valueOf(number).compareTo(decimal) != 0) {
                throw new CallbackRejectedException(
                        400,
                        "malformed",
                        "the variable '" + name + "' is a decimal number that a double cannot hold exactly");
            }
            return number;
        } else if (value instanceof String string) {
            text = string;
        } else {
            text = Json.write(value);
        }
        if (text.length() > config.getStringVariableLimit()) {
            throw new CallbackRejectedException(
                    400,
                    "malformed",
                    "the variable '" + name + "' is longer than the string-variable-limit of "
                            + config.getStringVariableLimit() + " characters");
        }
        return text;
    }

    /**
     * Restricts the correlation to waiting executions, so that it never starts a process through a message start
     * event of the same name. The public builder interface has no such switch; the implementation class has it. This
     * is the same approach as connectors/sms.
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    private static MessageCorrelationBuilder executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which n8n callbacks need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        return impl.executionsOnly();
    }
}
