/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.inbound;

import io.github.kthoms.operaton.connector.payments.PaymentsApiException;
import io.github.kthoms.operaton.connector.payments.PaymentsClient;
import io.github.kthoms.operaton.connector.payments.PaymentsConfig;
import io.github.kthoms.operaton.connector.payments.PaymentsException;
import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import io.github.kthoms.operaton.connector.payments.internal.Deadline;
import io.github.kthoms.operaton.connector.payments.internal.LongText;
import io.github.kthoms.operaton.connector.payments.internal.NotificationRejectedException;
import io.github.kthoms.operaton.connector.payments.internal.Op;
import io.github.kthoms.operaton.connector.payments.internal.Params;
import io.github.kthoms.operaton.connector.payments.internal.PaymentEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngines;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.Execution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles the notifications the payment providers send to the application: Adyen's HMAC-signed standard webhook,
 * Mollie's id-only webhook (verified by fetching the payment) and PayPal's webhook (verified with PayPal's
 * verify-webhook-signature). Framework neutral; the Spring Boot starter exposes it as a servlet endpoint, any other
 * web layer calls {@link #handle}.
 *
 * <p>A delivery is checked before anything is correlated: its size, then its authenticity. Each event of a verified
 * delivery is then correlated as the message of the connection ({@code message-name}) to the waiting executions whose
 * process instance holds the variable {@code correlation-variable} with the event's merchant reference as its value;
 * no process is started. A duplicate delivery of an event is dropped.
 *
 * <p>The answer decides what the provider does: 200 means "delivered" (also for an event that matches no waiting
 * execution, logged at info level); a delivery that is not authentic is answered 401, one that is not readable 400,
 * and anything else makes the provider retry: a temporary problem answers 503, any other failure 500, logged at
 * error level. Thread-safe.
 */
public final class PaymentsNotificationHandler {

    /** The largest delivery body accepted. */
    public static final int MAX_BODY_BYTES = 1024 * 1024;

    /**
     * The answer to send.
     *
     * @param status the HTTP status
     * @param body a short plain-text body, free of secrets and of the delivery's content
     */
    public record Response(int status, String body) {}

    /**
     * The answer for an unknown connection and for one without notifications. A connection that takes notifications
     * answers 200, 400, 401 or 503 instead, so a caller can tell which names take notifications; the names are not
     * secret, the notification secrets are.
     */
    private static final Response NOT_FOUND = new Response(404, "not found");

    private static final Logger LOG = LoggerFactory.getLogger(PaymentsNotificationHandler.class);
    private static final int SEEN_CAPACITY = 10_000;
    private static final int LONGEST_VALUE = 128;
    private static final int MAX_CAUSE_DEPTH = 16;

    private final PaymentsRegistry registry;
    private final ProcessEngine engine;
    private final RuntimeService runtime;
    private final ProcessEngineConfigurationImpl engineConfiguration;
    private final SeenEvents seen = new SeenEvents(SEEN_CAPACITY);
    private final Map<String, NotificationGate> gates = new ConcurrentHashMap<>();

    /**
     * The process instances an event was already correlated to, by event key, bounded like {@link #seen}: when a later
     * instance of the event fails (a lock conflict) and the provider delivers it again, the instances that got it
     * already are not given the message a second time (they may wait at their next catch event by then).
     */
    private final Map<String, Set<String>> correlated =
            Collections.synchronizedMap(new LinkedHashMap<String, Set<String>>(16, 0.75f, false) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Set<String>> eldest) {
                    return size() > SEEN_CAPACITY;
                }
            });

    /**
     * @param registry the connections; a connection verifies its provider's notifications when its settings allow it
     * @param engine the engine whose waiting executions are correlated
     * @throws PaymentsException when the string-variable-limit is below the longest value and the engine has no
     *     serializer for the JSON data format (Spin JSON)
     */
    public PaymentsNotificationHandler(PaymentsRegistry registry, ProcessEngine engine) {
        this.registry = registry;
        this.engine = engine;
        this.runtime = engine.getRuntimeService();
        this.engineConfiguration = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        if (registry.stringVariableLimit() < LONGEST_VALUE) {
            LongText.requireJsonSerializer(
                    engineConfiguration,
                    "Storing the values of a payment notification with a string-variable-limit of "
                            + registry.stringVariableLimit());
        }
    }

    /**
     * Verifies and correlates one delivery.
     *
     * @param connection the name of the connection the provider was told to call
     * @param headers the request headers by name (any case); a name may appear once
     * @param body the raw request body
     * @return the answer to send
     * @throws PaymentsException when the process engine of this handler was closed: nothing can be correlated any more,
     *     and an answer would tell the provider that a delivery was handled or refused
     */
    public Response handle(String connection, Map<String, List<String>> headers, byte[] body) {
        String engineName = engine.getName();
        if (engineName != null && ProcessEngines.getProcessEngines().get(engineName) != engine) {
            // the connection name is a caller's path segment: it stays out of the message
            throw new PaymentsException("The notification handler belongs to process engine '" + engineName
                    + "', which is closed (or was replaced by another engine of the same name); notifications cannot"
                    + " be correlated any more");
        }
        if (body.length > MAX_BODY_BYTES) {
            LOG.warn("Payments: notification of {} bytes refused (limit {})", body.length, MAX_BODY_BYTES);
            return new Response(413, "body too large");
        }
        PaymentsClient client;
        try {
            client = registry.connection(connection);
        } catch (PaymentsException e) {
            return NOT_FOUND;
        }
        PaymentsConfig config = client.config();
        if (!config.notificationsConfigured()) {
            return NOT_FOUND;
        }
        Map<String, List<String>> lower = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            // names are case-insensitive: two spellings of one name are merged, so a value is never silently dropped
            // and a signature header that appears twice is seen as two values, which the verifier refuses
            lower.merge(header.getKey().toLowerCase(Locale.ROOT), header.getValue(), (a, b) -> {
                List<String> merged = new ArrayList<>(a);
                merged.addAll(b);
                return merged;
            });
        }
        // Mollie's and PayPal's verification calls the provider with the connection's credentials for an anonymous
        // caller: bound it, and answer 503 at once so that a real provider delivers the notification again
        boolean calls = config.getProvider() != PaymentsConfig.Provider.ADYEN;
        NotificationGate gate = null;
        if (calls) {
            gate = gates.computeIfAbsent(
                    client.name(),
                    name -> new NotificationGate(
                            client.clock(),
                            config.getNotificationMaxConcurrent(),
                            config.getNotificationMaxPerMinute()));
            NotificationGate.Verdict verdict = gate.enter();
            if (verdict != NotificationGate.Verdict.ENTERED) {
                if (verdict == NotificationGate.Verdict.REFUSED_FIRST) {
                    LOG.warn(
                            "Payments connection '{}': notifications beyond notification-max-concurrent or"
                                    + " notification-max-per-minute are answered 503 (further refusals of this minute are"
                                    + " not logged)",
                            client.name());
                }
                return new Response(503, "busy, retry");
            }
        }
        List<PaymentEvent> events;
        try {
            // no internal retries and a deadline of one request: the provider repeats a delivery that is answered 503
            Op op = new Op(
                    "payments-notification",
                    client.name(),
                    new Params("payments-notification", Map.of()),
                    config,
                    client.http().withoutRetries(),
                    Deadline.after(config.getRequestTimeout()));
            events = client.api().notification(op, lower, body);
        } catch (NotificationRejectedException e) {
            LOG.warn(
                    "Payments connection '{}': notification refused ({}): {}",
                    client.name(),
                    e.status(),
                    e.getMessage());
            return new Response(e.status(), e.status() == 401 ? "not authentic" : "not readable");
        } catch (PaymentsApiException e) {
            if (e.httpStatus() == 404 || e.httpStatus() == 422) {
                LOG.warn(
                        "Payments connection '{}': notification names a payment the provider does not know",
                        client.name());
                return new Response(400, "unknown payment");
            }
            LOG.warn(
                    "Payments connection '{}': verifying a notification failed, answering 503: {}",
                    client.name(),
                    e.getMessage());
            return new Response(503, "cannot verify now, retry");
        } catch (PaymentsException e) {
            LOG.error("Payments connection '{}': verifying a notification failed, answering 503", client.name(), e);
            return new Response(503, "cannot verify now, retry");
        } finally {
            if (gate != null) {
                gate.leave();
            }
        }
        for (PaymentEvent event : events) {
            String id = client.name() + '\u0000' + event.eventId();
            if (!seen.reserve(id)) {
                LOG.debug("Payments connection '{}': event {} was handled before", client.name(), event.eventId());
                continue;
            }
            try {
                correlate(config, event, id);
            } catch (RuntimeException e) {
                seen.release(id);
                if (isTransient(e)) {
                    LOG.warn(
                            "Payments connection '{}': event {} hit a temporary conflict, answering 503",
                            client.name(),
                            event.eventId());
                    return new Response(503, "busy, retry");
                }
                LOG.error(
                        "Payments connection '{}': event {} could not be correlated, answering 500",
                        client.name(),
                        event.eventId(),
                        e);
                return new Response(500, "failed");
            }
        }
        return new Response(200, config.getProvider() == PaymentsConfig.Provider.ADYEN ? "[accepted]" : "ok");
    }

    private void correlate(PaymentsConfig config, PaymentEvent event, String key) {
        if (event.reference() == null) {
            LOG.info("Payments: event {} carries no merchant reference and cannot be correlated", event.eventId());
            return;
        }
        int limit = registry.stringVariableLimit();
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("paymentId", text(event.paymentId(), limit));
        variables.put("paymentStatus", text(event.status(), limit));
        variables.put("paymentEvent", text(event.event(), limit));
        event.extra()
                .forEach((name, value) -> variables.put(
                        "payment" + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1),
                        text(value, limit)));
        Set<String> instances = new LinkedHashSet<>();
        for (Execution execution : runtime.createExecutionQuery()
                .messageEventSubscriptionName(config.getMessageName())
                .processVariableValueEquals(config.getCorrelationVariable(), event.reference())
                .list()) {
            instances.add(execution.getProcessInstanceId());
        }
        Set<String> done = correlated.computeIfAbsent(key, k -> new LinkedHashSet<>());
        int count = 0;
        for (String instance : instances) {
            if (done.contains(instance)) {
                LOG.debug("Payments: event {} was correlated to process instance {} before", event.eventId(), instance);
                count++;
                continue;
            }
            try {
                runtime.createMessageCorrelation(config.getMessageName())
                        .processInstanceId(instance)
                        .setVariables(variables)
                        .correlate();
                done.add(instance);
                count++;
            } catch (MismatchingMessageCorrelationException e) {
                LOG.info(
                        "Payments: process instance {} no longer waits for message '{}'",
                        instance,
                        config.getMessageName());
            }
        }
        if (count == 0) {
            LOG.info(
                    "Payments: event {} matched no waiting execution of message '{}'",
                    event.eventId(),
                    config.getMessageName());
        } else {
            LOG.debug("Payments: event {} correlated to {} execution(s)", event.eventId(), count);
        }
    }

    private Object text(String value, int limit) {
        return LongText.textValue(value, limit, engineConfiguration);
    }

    private static boolean isTransient(RuntimeException e) {
        Throwable t = e;
        for (int depth = 0; t != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (t instanceof OptimisticLockingException) {
                return true;
            }
            t = t.getCause() == t ? null : t.getCause();
        }
        return false;
    }
}
