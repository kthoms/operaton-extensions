/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.callback;

import io.github.kthoms.operaton.connector.sms.DeliveryReport;
import io.github.kthoms.operaton.connector.sms.SmsException;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import io.github.kthoms.operaton.connector.sms.SmsReference;
import io.github.kthoms.operaton.connector.sms.internal.Json;
import io.github.kthoms.operaton.connector.sms.internal.LongText;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.VariableInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Verifies delivery-status callbacks and correlates their final status into the process instance that sent the
 * message, independent of the web stack ({@link SmsCallbackHttpServer} for a plain engine, the starter's controller
 * for Spring Boot).
 *
 * <p>Per callback: the provider configuration named in the path verifies the signature and reads the status; an
 * intermediate status (queued, sent, accepted, buffered) is acknowledged and not correlated; a final status is
 * correlated as BPMN message {@code statusMessageName} of the reference to its process instance, and only when that
 * instance's variable {@link SmsReference#awaitedVariable()} holds exactly this reference (the sender wrote it), with
 * the variables {@value #DELIVERY_STATUS}, {@value #PROVIDER_STATUS}, {@value #MESSAGE_ID}, {@value #ERROR_CODE},
 * {@value #REFERENCE} and {@value #PROVIDER}; the awaited variable is set to {@code null} in the same correlation. A
 * stale, replayed or made-up reference therefore matches nothing. Answers:
 *
 * <table>
 *   <caption>HTTP answers</caption>
 *   <tr><th>Status</th><th>When</th></tr>
 *   <tr><td>200</td><td>correlated, an intermediate status, or a repeated final status of a reference that was
 *       already correlated (also by another node or before a restart)</td></tr>
 *   <tr><td>400 / 405 / 415</td><td>unreadable callback, wrong method or media type</td></tr>
 *   <tr><td>403</td><td>missing or wrong signature</td></tr>
 *   <tr><td>404</td><td>no configuration of this name accepts callbacks (unknown, or without callback-url)</td></tr>
 *   <tr><td>409</td><td>no process instance waits for this reference: ended, superseded by a later send, or not
 *       yet at the catch event; or the instance changed concurrently in three attempts (the provider's retry may
 *       succeed)</td></tr>
 *   <tr><td>422</td><td>unknown status</td></tr>
 *   <tr><td>500</td><td>the correlation failed in the engine, or the status has a text longer than the registry's
 *       {@link SmsProviderRegistry#stringVariableLimit()} and the engine has no JSON serializer to store it (the
 *       provider retries; nothing is correlated)</td></tr>
 * </table>
 *
 * <p>Thread-safe. Callbacks for one reference are handled one at a time per handler, so concurrent repeats are
 * answered as duplicates; across nodes the engine state decides.
 */
public final class SmsCallbackHandler {

    public static final String DELIVERY_STATUS = "smsDeliveryStatus";
    public static final String PROVIDER_STATUS = "smsProviderStatus";
    public static final String MESSAGE_ID = "smsMessageId";
    public static final String ERROR_CODE = "smsErrorCode";
    public static final String REFERENCE = "smsReference";
    public static final String PROVIDER = "smsProvider";

    /** The number of correlated references remembered to answer repeated callbacks without a query. */
    public static final int DEFAULT_REMEMBERED_REFERENCES = 10_000;

    private static final Logger LOG = LoggerFactory.getLogger(SmsCallbackHandler.class);
    private static final int LOCK_STRIPES = 64;
    /** How often a correlation is tried when it meets a concurrent update of the process instance. */
    static final int CORRELATION_ATTEMPTS = 3;

    private static final int MAX_LOGGED_LENGTH = 120;

    /** An HTTP answer with a JSON body. */
    public record Response(int status, String body) {}

    private enum State {
        CORRELATED,
        AWAITED_NOT_WAITING,
        SUPERSEDED,
        ENDED,
        UNKNOWN_INSTANCE
    }

    private final RuntimeService runtimeService;
    private final HistoryService historyService;
    private final SmsProviderRegistry registry;
    private final ProcessEngine engine;
    private final Map<String, Boolean> correlated;
    private final Object[] locks = new Object[LOCK_STRIPES];

    public SmsCallbackHandler(ProcessEngine engine, SmsProviderRegistry registry) {
        this(engine, registry, DEFAULT_REMEMBERED_REFERENCES);
    }

    public SmsCallbackHandler(ProcessEngine engine, SmsProviderRegistry registry, int rememberedReferences) {
        Objects.requireNonNull(engine, "engine");
        this.runtimeService = Objects.requireNonNull(engine.getRuntimeService(), "runtimeService");
        this.historyService = Objects.requireNonNull(engine.getHistoryService(), "historyService");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.engine = engine;
        if (rememberedReferences < 1) {
            throw new IllegalArgumentException("rememberedReferences must be at least 1");
        }
        this.correlated = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > rememberedReferences;
            }
        };
        for (int i = 0; i < LOCK_STRIPES; i++) {
            locks[i] = new Object();
        }
        // fail when the handler is built, not on the first callback: a status that cannot be correlated is lost
        executionsOnly(runtimeService.createMessageCorrelation(SmsReference.DEFAULT_STATUS_MESSAGE));
    }

    /**
     * Restricts the correlation to waiting executions. A process instance id does not do that: without this switch the
     * engine starts a process through a message start event of the same name when the instance no longer waits (an
     * ended instance, a replayed callback), and answers as if the status had been correlated. The public builder
     * interface has no such switch; the implementation class has it on every supported minor (2.0, 2.1, 2.2, covered
     * by the tests of each).
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which SMS status callbacks need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }

    /** Handles one callback; never throws for a bad request, answers it instead. */
    public Response handle(CallbackRequest request) {
        String config = printable(request.config());
        SmsProviderRegistry.Entry entry = registry.contains(request.config()) ? registry.entry(request.config()) : null;
        if (entry == null || entry.config().getCallbackUrl() == null) {
            // one answer for unknown names and names without callbacks: it does not reveal which names exist
            LOG.warn(
                    "SMS callback for '{}' rejected: no SMS provider configuration of this name accepts callbacks",
                    config);
            return answer(404, "unknown_config", "no SMS callback endpoint of this name");
        }
        DeliveryReport report;
        SmsReference reference;
        try {
            report = entry.provider().parseCallback(request);
            if (!report.outcome().isFinal()) {
                LOG.debug(
                        "SMS {} of '{}' is {}: intermediate, not correlated",
                        printable(report.messageId()),
                        config,
                        printable(report.providerStatus()));
                return answer(200, "ignored", "intermediate status");
            }
            reference = SmsReference.parse(report.reference());
        } catch (CallbackRejectedException e) {
            LOG.warn("SMS callback for '{}' rejected ({}): {}", config, e.getCode(), printable(e.getMessage()));
            return answer(e.getStatus(), e.getCode(), e.getMessage());
        } catch (SmsException e) {
            LOG.warn("SMS callback for '{}' rejected (malformed): {}", config, printable(e.getMessage()));
            return answer(400, "malformed", e.getMessage());
        }
        String key = reference.toString();
        synchronized (locks[Math.floorMod(key.hashCode(), LOCK_STRIPES)]) {
            return correlate(report, reference, key);
        }
    }

    private Response correlate(DeliveryReport report, SmsReference reference, String key) {
        synchronized (correlated) {
            if (correlated.containsKey(key)) {
                LOG.debug(
                        "SMS {} already correlated; repeated {} acknowledged", key, printable(report.providerStatus()));
                return answer(200, "duplicate", "already correlated");
            }
        }
        Map<String, Object> variables = new HashMap<>();
        try {
            // text of the provider's callback, or built here: over the string-variable-limit it becomes a JSON object
            // value that reads back as the same string, and without a JSON serializer nothing is correlated
            variables.put(DELIVERY_STATUS, storable(report.outcome().name()));
            variables.put(PROVIDER_STATUS, storable(report.providerStatus()));
            variables.put(MESSAGE_ID, storable(report.messageId()));
            variables.put(ERROR_CODE, storable(report.errorCode()));
            variables.put(REFERENCE, storable(key));
            variables.put(PROVIDER, storable(report.provider()));
        } catch (SmsException e) {
            // the provider gets a 5xx and retries; the status is not dropped silently
            LOG.error(
                    "SMS {} ({}) cannot be stored as process variables, the status is not correlated: {}",
                    key,
                    printable(report.providerStatus()),
                    e.getMessage(),
                    e);
            return answer(500, "not_storable", "the status cannot be stored as process variables");
        }
        // the reference is answered once: a replay of it matches nothing afterwards
        variables.put(reference.awaitedVariable(), null);
        for (int attempt = 1; ; attempt++) {
            try {
                MessageCorrelationBuilder builder = runtimeService
                        .createMessageCorrelation(reference.statusMessageName())
                        .processInstanceId(reference.processInstanceId())
                        .processInstanceVariableEquals(reference.awaitedVariable(), key);
                executionsOnly(builder);
                builder.setVariables(variables).correlateWithResult();
                break;
            } catch (MismatchingMessageCorrelationException e) {
                return notCorrelated(report, reference, key, "no execution waits for it");
            } catch (OptimisticLockingException e) {
                if (attempt < CORRELATION_ATTEMPTS) {
                    // a concurrent change of the instance (another callback, a job): the engine's usual remedy
                    LOG.debug(
                            "Correlating SMS {} met a concurrent update; attempt {} of {}",
                            key,
                            attempt + 1,
                            CORRELATION_ATTEMPTS);
                    continue;
                }
                return notCorrelated(
                        report,
                        reference,
                        key,
                        "the process instance changed concurrently in " + CORRELATION_ATTEMPTS + " attempts");
            } catch (RuntimeException e) {
                LOG.error("Correlating SMS {} ({}) failed", key, printable(report.providerStatus()), e);
                return answer(500, "correlation_failed", "the engine could not correlate the status");
            }
        }
        remember(key);
        LOG.debug("SMS {} {} correlated to process instance {}", key, report.outcome(), reference.processInstanceId());
        return answer(200, "correlated", report.outcome().name());
    }

    /** A final status that did not correlate: a repeat of one that did (200), or one nobody waits for (409). */
    private Response notCorrelated(DeliveryReport report, SmsReference reference, String key, String reason) {
        State state = state(reference, key);
        if (state == State.CORRELATED) {
            remember(key);
            LOG.debug(
                    "SMS {} was already correlated; repeated {} acknowledged", key, printable(report.providerStatus()));
            return answer(200, "duplicate", "already correlated");
        }
        String status = printable(report.providerStatus());
        switch (state) {
            case AWAITED_NOT_WAITING ->
                // the instance holds this reference but is not at the catch event: the model lost the status
                LOG.error(
                        "SMS {} is {}, but process instance {} does not wait for message '{}' ({}); the status is lost"
                                + " unless the provider retries: put the catch event directly after the send task",
                        key,
                        status,
                        reference.processInstanceId(),
                        reference.statusMessageName(),
                        reason);
            case UNKNOWN_INSTANCE ->
                // not committed yet (an IMMEDIATE send whose callback overtook the commit), or never existed
                LOG.error(
                        "SMS {} is {}, but process instance {} is not known to this engine ({}); the status is lost"
                                + " unless the provider retries",
                        key,
                        status,
                        reference.processInstanceId(),
                        reason);
            default ->
                LOG.warn(
                        "SMS {} is {}, but process instance {} no longer waits for this reference ({}; {})",
                        key,
                        status,
                        reference.processInstanceId(),
                        state == State.ENDED ? "it has ended" : "superseded by a later send",
                        reason);
        }
        return answer(409, "not_waiting", "no process instance waits for this SMS reference");
    }

    /**
     * Where the reference stands in the engine. Correlated means: the instance's {@value #REFERENCE} holds it and
     * the awaited variable no longer does (a connector output mapped to {@value #REFERENCE} sets the first before
     * any callback; the second tells the two apart).
     */
    private State state(SmsReference reference, String key) {
        String processInstanceId = reference.processInstanceId();
        Object storedReference = null;
        Object awaited = null;
        if (runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .count()
                > 0) {
            for (VariableInstance variable : runtimeService
                    .createVariableInstanceQuery()
                    .processInstanceIdIn(processInstanceId)
                    .variableNameIn(REFERENCE, reference.awaitedVariable())
                    .list()) {
                if (processInstanceId.equals(variable.getExecutionId())) {
                    if (REFERENCE.equals(variable.getName())) {
                        storedReference = variable.getValue();
                    } else {
                        awaited = variable.getValue();
                    }
                }
            }
            if (key.equals(awaited)) {
                return State.AWAITED_NOT_WAITING;
            }
            return key.equals(storedReference) ? State.CORRELATED : State.SUPERSEDED;
        }
        if (historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .count()
                == 0) {
            return State.UNKNOWN_INSTANCE;
        }
        for (HistoricVariableInstance variable : historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableNameIn(REFERENCE, reference.awaitedVariable())
                .list()) {
            if (processInstanceId.equals(variable.getExecutionId())) {
                if (REFERENCE.equals(variable.getName())) {
                    storedReference = variable.getValue();
                } else {
                    awaited = variable.getValue();
                }
            }
        }
        return key.equals(storedReference) && !key.equals(awaited) ? State.CORRELATED : State.ENDED;
    }

    private void remember(String key) {
        synchronized (correlated) {
            correlated.put(key, Boolean.TRUE);
        }
    }

    /**
     * A value for a text variable: the text, or a JSON object value when it is longer than the string-variable-limit.
     *
     * @throws SmsException when the engine has no JSON serializer
     */
    private Object storable(String text) {
        int limit = registry.stringVariableLimit();
        if (text == null || text.length() <= limit) {
            return text;
        }
        // read only for a text over the limit: it tells whether the engine can store a JSON object value
        if (!(engine.getProcessEngineConfiguration() instanceof ProcessEngineConfigurationImpl configuration)) {
            throw new SmsException("The engine's configuration is not a ProcessEngineConfigurationImpl: cannot tell"
                    + " whether it can store a text of " + text.length() + " characters (string-variable-limit "
                    + limit + ") as a JSON object value");
        }
        return LongText.value(text, limit, configuration);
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

    private static Response answer(int status, String result, String detail) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("result", result);
        body.put("detail", detail);
        return new Response(status, Json.write(body));
    }
}
