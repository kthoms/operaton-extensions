/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.internal;

import io.github.kthoms.operaton.connector.twilio.TwilioAccountConfig;
import io.github.kthoms.operaton.connector.twilio.TwilioAccountRegistry;
import io.github.kthoms.operaton.connector.twilio.TwilioApiException;
import io.github.kthoms.operaton.connector.twilio.TwilioClient;
import io.github.kthoms.operaton.connector.twilio.TwilioException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The four operations. Each is one connector id and one delegate; all take the same named parameters, which
 * the README documents. Not API.
 */
public enum TwilioAction {
    SEND_MESSAGE(
            "twilio-send-message",
            Set.of(
                    "to",
                    "from",
                    "messagingServiceSid",
                    "body",
                    "mediaUrl",
                    "contentSid",
                    "contentVariables",
                    "statusCallback")) {
        @Override
        Map<String, Object> run(TwilioClient client, TwilioParams p, Function<String, TypedValue> variables) {
            return sendMessage(client, p);
        }
    },
    FETCH_MESSAGE("twilio-fetch-message", Set.of("messageSid")) {
        @Override
        Map<String, Object> run(TwilioClient client, TwilioParams p, Function<String, TypedValue> variables) {
            String sid = p.requiredString("messageSid");
            if (!SID.matcher(sid).matches()) {
                throw p.invalid("messageSid", "a Twilio SID (two capital letters and 32 hex digits)");
            }
            return messageResult(client.fetchMessage(sid), false);
        }
    },
    VERIFY_START("twilio-verify-start", Set.of("to", "channel", "verifyServiceSid", "locale")) {
        @Override
        Map<String, Object> run(TwilioClient client, TwilioParams p, Function<String, TypedValue> variables) {
            return verifyStart(client, p);
        }
    },
    VERIFY_CHECK("twilio-verify-check", Set.of("to", "verificationSid", "code", "codeVariable", "verifyServiceSid")) {
        @Override
        Map<String, Object> run(TwilioClient client, TwilioParams p, Function<String, TypedValue> variables) {
            return verifyCheck(client, p, variables);
        }
    };

    private static final Logger LOG = LoggerFactory.getLogger(TwilioAction.class);
    private static final Pattern SID = Pattern.compile("[A-Z]{2}[0-9a-fA-F]{32}");
    private static final Pattern CONTENT_SID = Pattern.compile("HX[0-9a-fA-F]{32}");
    private static final Pattern MESSAGING_SERVICE_SID = Pattern.compile("MG[0-9a-fA-F]{32}");
    private static final Pattern VERIFY_SERVICE_SID = Pattern.compile("VA[0-9a-fA-F]{32}");
    private static final Pattern VERIFICATION_SID = Pattern.compile("VE[0-9a-fA-F]{32}");
    private static final Pattern CODE = Pattern.compile("[0-9]{4,10}");
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2,3}(-[A-Za-z0-9]{2,8})?");
    private static final Set<String> CHANNELS = Set.of("sms", "call", "whatsapp", "email");
    private static final Set<String> BPMN_ERROR_KINDS = Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT");
    private static final int ASSUMED_ERROR_MESSAGE_LENGTH = 512;
    private static final int ASSUMED_PRICE_LENGTH = 32;
    private static final int MAX_MEDIA = 10;
    private static final int MAX_BODY = 1600;

    private final String id;
    private final Set<String> parameters;

    TwilioAction(String id, Set<String> operationParameters) {
        this.id = id;
        Set<String> all = new LinkedHashSet<>(operationParameters);
        all.add("account");
        all.add("bpmnErrorOn");
        this.parameters = Set.copyOf(all);
    }

    private static final Set<String> MESSAGE_RESULTS = new LinkedHashSet<>(List.of(
            "messageSid",
            "status",
            "to",
            "from",
            "messagingServiceSid",
            "direction",
            "numSegments",
            "numMedia",
            "errorCode",
            "errorMessage",
            "dateCreated",
            "dateSent",
            "dateUpdated",
            "price",
            "priceUnit"));
    private static final Set<String> VERIFY_START_RESULTS =
            new LinkedHashSet<>(List.of("verificationSid", "status", "channel", "to"));
    private static final Set<String> VERIFY_CHECK_RESULTS =
            new LinkedHashSet<>(List.of("verificationSid", "status", "channel", "to", "approved"));

    /** The names of the results this operation returns, known before the call (the delegates validate {@code omitResults} with it). */
    public Set<String> resultNames() {
        return switch (this) {
            case SEND_MESSAGE, FETCH_MESSAGE -> MESSAGE_RESULTS;
            case VERIFY_START -> VERIFY_START_RESULTS;
            case VERIFY_CHECK -> VERIFY_CHECK_RESULTS;
        };
    }

    /** Whether the operation changes something at Twilio (sends a message or a verification, checks a code). */
    public boolean changesTwilio() {
        return this != FETCH_MESSAGE;
    }

    /**
     * The longest text each text result of this operation can hold, known before the call. The numbers come from the
     * formats the code itself validates or from Twilio's documentation: a SID is 34 characters (two letters and 32
     * hex digits); a message date is RFC 2822 (31 characters, for example {@code Thu, 30 Jul 2015 20:12:31 +0000},
     * <a href="https://www.twilio.com/docs/messaging/api/message-resource">Message resource</a>); the message
     * statuses of that page end with {@code partially_delivered} (19) and the directions with
     * {@code outbound-reply} (14); the Verify statuses end with {@code max_attempts_reached} (20,
     * <a href="https://www.twilio.com/docs/verify/api/verification">Verification resource</a>) and the channel is one
     * of {@link #CHANNELS} (8); a message address is an E.164 number (16 with the plus sign) with the 9-character
     * {@code whatsapp:} prefix at most (25), the sender may also be an alphanumeric id of 11; the {@code to} of a
     * verification is an E.164 number (16) or an email address (254, RFC 5321). Twilio documents no maximum for
     * {@code errorMessage} (a nullable string that holds one sentence of its error catalogue) and for {@code price}
     * (a decimal string): they are <strong>assumed</strong> to fit {@value #ASSUMED_ERROR_MESSAGE_LENGTH} and
     * {@value #ASSUMED_PRICE_LENGTH}. The numbers (counters, {@code approved}) are not texts.
     */
    public Map<String, Integer> resultTextBounds() {
        Map<String, Integer> bounds = new LinkedHashMap<>();
        switch (this) {
            case SEND_MESSAGE, FETCH_MESSAGE -> {
                bounds.put("messageSid", 34);
                bounds.put("status", 19);
                bounds.put("to", 25);
                bounds.put("from", 25);
                bounds.put("messagingServiceSid", 34);
                bounds.put("direction", 14);
                bounds.put("errorMessage", ASSUMED_ERROR_MESSAGE_LENGTH);
                bounds.put("dateCreated", 31);
                bounds.put("dateSent", 31);
                bounds.put("dateUpdated", 31);
                bounds.put("price", ASSUMED_PRICE_LENGTH);
                bounds.put("priceUnit", 3);
            }
            case VERIFY_START, VERIFY_CHECK -> {
                bounds.put("verificationSid", 34);
                bounds.put("status", 20);
                bounds.put("channel", 8);
                bounds.put("to", 254);
            }
        }
        return bounds;
    }

    /**
     * The length of the longest text the result of this operation can hold when the results in {@code omitted} are
     * not stored (see {@link #resultTextBounds()}); 0 when nothing is left.
     */
    public int longestResultText(Set<String> omitted) {
        int longest = 0;
        for (Map.Entry<String, Integer> bound : resultTextBounds().entrySet()) {
            if (!omitted.contains(bound.getKey())) {
                longest = Math.max(longest, bound.getValue());
            }
        }
        return longest;
    }

    /** The name of a non-omitted result with the longest bound (see {@link #longestResultText}), or null. */
    public String longestResultName(Set<String> omitted) {
        String name = null;
        int longest = 0;
        for (Map.Entry<String, Integer> bound : resultTextBounds().entrySet()) {
            if (!omitted.contains(bound.getKey()) && bound.getValue() > longest) {
                longest = bound.getValue();
                name = bound.getKey();
            }
        }
        return name;
    }

    /** The connector id, for example {@code twilio-send-message}. */
    public String id() {
        return id;
    }

    /**
     * Runs the action for a connector call in the engine that executes the current command: strict about parameter
     * names, and a {@code codeVariable} is read from the execution that runs the connector.
     */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(TwilioAccountRegistry.current(), parameters, Set.of(), true, Executions::currentVariable);
    }

    /**
     * Runs the action against {@code registry}.
     *
     * @param extraParameters further parameter names the caller accepts (the delegates' {@code resultPrefix}); they
     *     are removed before the operation sees the parameters
     * @param strict whether an unknown parameter name fails the call (connectors) or is ignored (delegates, which read
     *     all local variables); names that look like credentials always fail
     * @param variables reads a variable of the running execution by name, for {@code codeVariable}
     * @throws BpmnError when Twilio answers with a failure that {@code bpmnErrorOn} selects and that may become one
     * @throws TwilioException for every other failure
     */
    public Map<String, Object> execute(
            TwilioAccountRegistry registry,
            Map<String, Object> parameters,
            Set<String> extraParameters,
            boolean strict,
            Function<String, TypedValue> variables) {
        Set<String> allowed = new LinkedHashSet<>(this.parameters);
        allowed.addAll(extraParameters);
        Map<String, Object> own = new LinkedHashMap<>(parameters);
        extraParameters.forEach(own::remove);
        TwilioParams params = new TwilioParams(id, own, allowed, strict);
        List<String> selectors = bpmnErrorOn(params);
        TwilioClient client = registry.account(params.string("account"));
        try {
            return run(client, params, variables);
        } catch (TwilioApiException e) {
            // a Twilio error code is more specific than an HTTP status kind: it wins when both are selected
            String code = null;
            for (String selector : selectors) {
                String candidate = e.bpmnErrorCodeFor(selector);
                if (candidate != null && (code == null || selector.chars().allMatch(Character::isDigit))) {
                    code = candidate;
                }
            }
            if (code != null) {
                throw new BpmnError(code, e.getMessage(), e);
            }
            throw e;
        }
    }

    abstract Map<String, Object> run(TwilioClient client, TwilioParams params, Function<String, TypedValue> variables);

    private List<String> bpmnErrorOn(TwilioParams params) {
        List<String> selectors = new ArrayList<>();
        for (String selector : params.stringList("bpmnErrorOn")) {
            String normalized = selector.toUpperCase(Locale.ROOT).replace('-', '_');
            if (normalized.matches("[0-9]{3,6}")) {
                if (TwilioApiException.neverBpmnErrorCode(Integer.parseInt(normalized))) {
                    throw new TwilioException(id + ": parameter 'bpmnErrorOn' entry " + normalized
                            + " is an authentication, throttling or server error code and can never become a BPMN"
                            + " error: it fails the task so that it shows as an incident");
                }
            } else if (!BPMN_ERROR_KINDS.contains(normalized)) {
                throw new TwilioException(id + ": parameter 'bpmnErrorOn' has an unknown entry; allowed: "
                        + new TreeSet<>(BPMN_ERROR_KINDS) + " or a Twilio error code such as 21211");
            }
            selectors.add(normalized);
        }
        return selectors;
    }

    // --- send ------------------------------------------------------------------------------------

    private static Map<String, Object> sendMessage(TwilioClient client, TwilioParams p) {
        TwilioAccountConfig config = client.config();
        String to = p.requiredString("to");
        if (!Phones.isAddress(to)) {
            throw p.invalid("to", "an E.164 number such as +4915112345678, or whatsapp:+4915112345678");
        }
        boolean whatsapp = Phones.isWhatsapp(to);
        Map<String, List<String>> form = new LinkedHashMap<>();
        form.put("To", List.of(to));

        String from = p.string("from");
        String service = p.string("messagingServiceSid");
        if (from != null && service != null) {
            throw new TwilioException(p.operation() + ": set either 'from' or 'messagingServiceSid', not both");
        }
        if (from == null && service == null) {
            from = config.getDefaultFrom() != null && !config.getDefaultFrom().isBlank()
                    ? config.getDefaultFrom().strip()
                    : null;
            service = from == null
                            && config.getDefaultMessagingServiceSid() != null
                            && !config.getDefaultMessagingServiceSid().isBlank()
                    ? config.getDefaultMessagingServiceSid().strip()
                    : null;
        }
        if (from != null) {
            if (!Phones.isAddress(from) && !Phones.isAlphanumericSender(from)) {
                throw p.invalid("from", "an E.164 number, a whatsapp: number or an alphanumeric sender id");
            }
            if (whatsapp != Phones.isWhatsapp(from)) {
                throw new TwilioException(p.operation()
                        + ": 'to' and 'from' must both be WhatsApp addresses (whatsapp:+...) or both be plain");
            }
            form.put("From", List.of(from));
        } else if (service != null) {
            if (!MESSAGING_SERVICE_SID.matcher(service).matches()) {
                throw p.invalid("messagingServiceSid", "'MG' plus 32 hex digits");
            }
            form.put("MessagingServiceSid", List.of(service));
        } else {
            throw new TwilioException(p.operation()
                    + ": no sender: set 'from' or 'messagingServiceSid', or default-from or"
                    + " default-messaging-service-sid on the account");
        }

        String body = p.string("body");
        List<String> media = p.stringList("mediaUrl", "\\s+");
        String contentSid = p.string("contentSid");
        if (contentSid != null) {
            if (body != null || !media.isEmpty()) {
                throw new TwilioException(p.operation() + ": 'contentSid' (a template) excludes 'body' and 'mediaUrl'");
            }
            if (!CONTENT_SID.matcher(contentSid).matches()) {
                throw p.invalid("contentSid", "'HX' plus 32 hex digits");
            }
            form.put("ContentSid", List.of(contentSid));
            String variables = contentVariables(p);
            if (variables != null) {
                form.put("ContentVariables", List.of(variables));
            }
        } else {
            if (p.raw("contentVariables") != null) {
                throw new TwilioException(p.operation() + ": 'contentVariables' needs 'contentSid'");
            }
            if (body == null && media.isEmpty()) {
                throw new TwilioException(p.operation() + ": nothing to send: set 'body', 'mediaUrl' or 'contentSid'");
            }
            if (body != null) {
                if (body.length() > MAX_BODY) {
                    throw p.invalid("body", "at most " + MAX_BODY + " characters (SMS, MMS and WhatsApp alike)");
                }
                form.put("Body", List.of(body));
            }
            if (!media.isEmpty()) {
                if (media.size() > MAX_MEDIA) {
                    throw p.invalid("mediaUrl", "at most " + MAX_MEDIA + " URLs");
                }
                for (String url : media) {
                    requireHttpUrl(p, "mediaUrl", url);
                }
                form.put("MediaUrl", media);
            }
        }

        String callback = p.string("statusCallback");
        if (callback == null
                && config.getDefaultStatusCallback() != null
                && !config.getDefaultStatusCallback().isBlank()) {
            callback = config.getDefaultStatusCallback().strip();
        }
        if (callback != null) {
            callback = Urls.checkCallback(p.operation() + ": parameter ", "'statusCallback'", callback);
            form.put("StatusCallback", List.of(callback));
        }

        Map<String, Object> answer = client.sendMessage(form);
        Map<String, Object> result = messageResult(answer, true);
        LOG.debug("{} sent message {} to {}", p.operation(), result.get("messageSid"), Phones.mask(to));
        return result;
    }

    private static String contentVariables(TwilioParams p) {
        Object raw = p.raw("contentVariables");
        if (raw == null) {
            return null;
        }
        if (raw instanceof Map<?, ?> map) {
            return Json.write(map);
        }
        String text = p.string("contentVariables");
        if (text == null) {
            return null;
        }
        try {
            Json.readObject(text);
        } catch (TwilioException e) {
            throw new TwilioException(
                    p.operation() + ": parameter 'contentVariables' must be a map or the text of a JSON object", e);
        }
        return text;
    }

    private static void requireHttpUrl(TwilioParams p, String name, String value) {
        Urls.checkAbsoluteHttp(p.operation() + ": parameter ", "'" + name + "'", value);
    }

    // --- verify ----------------------------------------------------------------------------------

    private static String verifyServiceSid(TwilioClient client, TwilioParams p) {
        String sid = p.string("verifyServiceSid");
        if (sid == null
                && client.config().getDefaultVerifyServiceSid() != null
                && !client.config().getDefaultVerifyServiceSid().isBlank()) {
            sid = client.config().getDefaultVerifyServiceSid().strip();
        }
        if (sid == null) {
            throw new TwilioException(p.operation()
                    + ": no Verify service: set 'verifyServiceSid' or default-verify-service-sid on the account");
        }
        if (!VERIFY_SERVICE_SID.matcher(sid).matches()) {
            throw p.invalid("verifyServiceSid", "'VA' plus 32 hex digits");
        }
        return sid;
    }

    private static Map<String, Object> verifyStart(TwilioClient client, TwilioParams p) {
        String channel =
                p.string("channel") == null ? "sms" : p.string("channel").toLowerCase(Locale.ROOT);
        if (!CHANNELS.contains(channel)) {
            throw p.invalid("channel", "one of " + new TreeSet<>(CHANNELS));
        }
        String to = p.requiredString("to");
        if ("email".equals(channel) ? !to.matches("[^@\\s]+@[^@\\s]+") : !Phones.isE164(to)) {
            throw p.invalid(
                    "to",
                    "email".equals(channel)
                            ? "an email address for channel 'email'"
                            : "an E.164 number such as +4915112345678 (without a whatsapp: prefix; the channel selects WhatsApp)");
        }
        Map<String, List<String>> form = new LinkedHashMap<>();
        form.put("To", List.of(to));
        form.put("Channel", List.of(channel));
        String locale = p.string("locale");
        if (locale != null) {
            if (!LOCALE.matcher(locale).matches()) {
                throw p.invalid("locale", "a language tag such as 'de' or 'pt-BR'");
            }
            form.put("Locale", List.of(locale));
        }
        Map<String, Object> answer = client.startVerification(verifyServiceSid(client, p), form);
        LOG.debug("{} started verification {} for {}", p.operation(), answer.get("sid"), Phones.mask(to));
        return verificationResult(answer, false);
    }

    private static Map<String, Object> verifyCheck(
            TwilioClient client, TwilioParams p, Function<String, TypedValue> variables) {
        String to = p.string("to");
        String verificationSid = p.string("verificationSid");
        if ((to == null) == (verificationSid == null)) {
            throw new TwilioException(p.operation() + ": set exactly one of 'to' and 'verificationSid'");
        }
        String code = code(p, variables);
        if (!CODE.matcher(code).matches()) {
            throw p.invalid("code", "4 to 10 digits");
        }
        Map<String, List<String>> form = new LinkedHashMap<>();
        if (to != null) {
            if (!Phones.isE164(to) && !to.matches("[^@\\s]+@[^@\\s]+")) {
                throw p.invalid("to", "an E.164 number or an email address");
            }
            form.put("To", List.of(to));
        } else {
            if (!VERIFICATION_SID.matcher(verificationSid).matches()) {
                throw p.invalid("verificationSid", "'VE' plus 32 hex digits");
            }
            form.put("VerificationSid", List.of(verificationSid));
        }
        form.put("Code", List.of(code));
        return verificationResult(client.checkVerification(verifyServiceSid(client, p), form), true);
    }

    /**
     * The code, from {@code code} (text) or from the transient variable named by {@code codeVariable}. The variable is
     * the way to keep the code out of the database and the history: an input parameter becomes a local variable that
     * the history stores, a transient variable is never persisted.
     */
    private static String code(TwilioParams p, Function<String, TypedValue> variables) {
        String variable = p.string("codeVariable");
        if (variable == null) {
            Object raw = p.raw("code");
            if (raw != null && !(raw instanceof CharSequence)) {
                throw p.invalid("code", "text (a number would lose leading zeros)");
            }
            return p.requiredString("code");
        }
        if (p.raw("code") != null) {
            throw new TwilioException(p.operation() + ": set either 'code' or 'codeVariable', not both");
        }
        TypedValue typed = variables.apply(variable);
        if (typed == null) {
            throw new TwilioException(p.operation() + ": the variable '" + variable
                    + "' named by 'codeVariable' does not exist. A transient variable lives for the current command"
                    + " only and does not survive a transaction boundary: do not put asyncBefore (or any wait state)"
                    + " between the step that sets it and this task");
        }
        if (!typed.isTransient()) {
            throw new TwilioException(p.operation() + ": the variable '" + variable
                    + "' named by 'codeVariable' is not transient: a persisted variable ends up in the database and"
                    + " the history. Set the code as a transient variable, for example"
                    + " taskService.complete(id, Variables.putValueTyped(name, Variables.stringValue(code, true)))");
        }
        if (!(typed.getValue() instanceof CharSequence text) || text.toString().isBlank()) {
            throw new TwilioException(p.operation() + ": the variable '" + variable
                    + "' named by 'codeVariable' must hold the code as text");
        }
        return text.toString().strip();
    }

    // --- results ---------------------------------------------------------------------------------

    /**
     * @param confirmedWrite whether Twilio has confirmed a send that a retry would repeat: a counter it answers with a
     *     non-numeric value is then logged at WARN and left out of the result (ERR-9) instead of failing the call; a
     *     fetch reads only and fails loudly
     */
    private static Map<String, Object> messageResult(Map<String, Object> m, boolean confirmedWrite) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("messageSid", m.get("sid"));
        result.put("status", m.get("status"));
        result.put("to", m.get("to"));
        result.put("from", m.get("from"));
        result.put("messagingServiceSid", m.get("messaging_service_sid"));
        result.put("direction", m.get("direction"));
        putNumber(result, "numSegments", m, "num_segments", confirmedWrite);
        putNumber(result, "numMedia", m, "num_media", confirmedWrite);
        putNumber(result, "errorCode", m, "error_code", confirmedWrite);
        result.put("errorMessage", m.get("error_message"));
        result.put("dateCreated", m.get("date_created"));
        result.put("dateSent", m.get("date_sent"));
        result.put("dateUpdated", m.get("date_updated"));
        result.put("price", m.get("price"));
        result.put("priceUnit", m.get("price_unit"));
        return result;
    }

    private static Map<String, Object> verificationResult(Map<String, Object> m, boolean check) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("verificationSid", m.get("sid"));
        result.put("status", m.get("status"));
        result.put("channel", m.get("channel"));
        result.put("to", m.get("to"));
        if (check) {
            result.put("approved", "approved".equals(m.get("status")));
        }
        return result;
    }

    private static void putNumber(
            Map<String, Object> result, String name, Map<String, Object> m, String field, boolean confirmedWrite) {
        try {
            result.put(name, number(m.get(field), field));
        } catch (TwilioException e) {
            if (!confirmedWrite) {
                throw e;
            }
            // ERR-9: Twilio has accepted the message, a failure now would make the job retry send it again
            LOG.warn(
                    "Twilio accepted message {} (status {}) but answered a non-numeric '{}': leaving the result"
                            + " variable '{}' unset.",
                    sanitise(m.get("sid")),
                    sanitise(m.get("status")),
                    field,
                    name);
        }
    }

    /** An external value for a log line: control characters replaced, cut to 200 characters. */
    private static String sanitise(Object value) {
        if (value == null) {
            return "";
        }
        String clean = value.toString().replaceAll("\\p{Cntrl}", "_");
        return clean.length() <= 200 ? clean : clean.substring(0, 200);
    }

    /** Twilio sends some counters as JSON numbers and some as text; both become a long, absent stays absent. */
    private static Object number(Object value, String field) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException e) {
            throw new TwilioException("Twilio answered a non-numeric '" + field + "'", e);
        }
    }
}
