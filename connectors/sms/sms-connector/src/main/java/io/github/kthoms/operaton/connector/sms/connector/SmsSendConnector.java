/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.connector;

import io.github.kthoms.operaton.connector.sms.DeliveryMode;
import io.github.kthoms.operaton.connector.sms.SmsException;
import io.github.kthoms.operaton.connector.sms.SmsMessage;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import io.github.kthoms.operaton.connector.sms.SmsSendException;
import io.github.kthoms.operaton.connector.sms.SmsSender;
import io.github.kthoms.operaton.connector.sms.internal.SmsParams;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code sms-send} connector. Stateless apart from its interceptors, so the single instance that
 * the Connect SPI hands to every service task is safe under the job executor. It must run in a
 * service task of a process instance, whose id the delivery callbacks are correlated to.
 */
public final class SmsSendConnector extends AbstractConnector<SmsRequest, SmsResponse> {

    private static final Logger LOG = LoggerFactory.getLogger(SmsSendConnector.class);
    private static final int MAX_LOGGED_MESSAGE_ID_LENGTH = 200;

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "sms-send";

    SmsSendConnector() {
        super(ID);
    }

    @Override
    public SmsRequest createRequest() {
        return new SmsRequest(this);
    }

    @Override
    public SmsResponse execute(SmsRequest request) {
        AbstractRequestInvocation<SmsSendConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        Map<String, Object> parameters = request.getRequestParameters();
                        SmsProviderRegistry registry = SmsProviderRegistry.current();
                        SmsMessage message = SmsParams.message(parameters, registry, Set.of());
                        DeliveryMode mode = SmsParams.deliveryMode(parameters);
                        requireMappableBeforeSending(registry, message, mode);
                        SmsSender.Dispatch dispatch = new SmsSender(registry).send(message, mode, execution());
                        requireMappable(dispatch, registry.stringVariableLimit());
                        return dispatch.toMap();
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new SmsResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new SmsException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * Refuses, before the provider is called, a send whose result may not fit a String variable: the connector
     * cannot convert (the output mapping stores its response), and a failure after the provider accepted the message
     * would make the job retry send it again. The bound is the one the delegate uses, {@link
     * SmsSender#longestResultText}; it is refused whenever it exceeds the limit, with or without Spin.
     */
    private static void requireMappableBeforeSending(
            SmsProviderRegistry registry, SmsMessage message, DeliveryMode mode) {
        SmsProviderRegistry.Entry entry = registry.entry(message.config());
        int bound = SmsSender.longestResultText(entry, mode);
        int limit = registry.stringVariableLimit();
        if (bound > limit) {
            throw new SmsException("Refused connector '" + ID + "' before the call to SMS provider configuration '"
                    + entry.name() + "': its result may hold a text of " + bound
                    + " characters and the string-variable-limit is only " + limit
                    + ". The connector leaves storing to the output mapping, which cannot store a longer text, and a"
                    + " failure after the provider accepted the message would make every job retry send it again."
                    + " Raise the string-variable-limit to at least " + bound + " (at most "
                    + SmsProviderRegistry.MAX_STRING_VARIABLE_LIMIT + ") or use the delegate, which stores a longer"
                    + " text as a JSON object value.");
        }
    }

    /**
     * The connector stores nothing itself: the response reaches variables through the modeller's output mapping,
     * where a text longer than the string-variable-limit would fail the database write after the provider accepted
     * the message. Say so here, loudly, instead; a delegate stores such a text as a JSON object value.
     */
    private static void requireMappable(SmsSender.Dispatch dispatch, int limit) {
        if (dispatch.result() == null) {
            return;
        }
        requireMappable(dispatch, dispatch.result().messageId(), "message id", limit);
        requireMappable(dispatch, dispatch.result().providerStatus(), "status", limit);
    }

    private static void requireMappable(SmsSender.Dispatch dispatch, String value, String what, int limit) {
        if (value != null && value.length() > limit) {
            // the provider accepted the message: the only trace of it is this line
            LOG.error(
                    "SMS {} was accepted by '{}' (provider message id: {}) but its {} has {} characters, more than the"
                            + " string-variable-limit of {}; failing the job, whose retry sends the SMS again",
                    dispatch.reference(),
                    dispatch.config(),
                    printable(dispatch.result().messageId(), MAX_LOGGED_MESSAGE_ID_LENGTH),
                    what,
                    value.length(),
                    limit);
            throw new SmsSendException(
                    "'" + dispatch.config() + "' accepted SMS " + dispatch.reference() + " but answered with a " + what
                            + " of " + value.length() + " characters, more than the string-variable-limit of " + limit
                            + ": the connector leaves storing to the output mapping, which cannot store it; use the"
                            + " delegate, which stores a longer text as a JSON object value",
                    dispatch.provider(),
                    200,
                    null);
        }
    }

    /** Provider-supplied text for a log line: control and line-separator characters replaced, length capped. */
    static String printable(String text, int maxLength) {
        if (text == null) {
            return "none";
        }
        StringBuilder out = new StringBuilder(Math.min(text.length(), maxLength) + 3);
        for (int i = 0; i < text.length() && i < maxLength; i++) {
            char c = text.charAt(i);
            int type = Character.getType(c);
            boolean unsafe = Character.isISOControl(c)
                    || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR;
            out.append(unsafe ? '?' : c);
        }
        if (text.length() > maxLength) {
            out.append("...");
        }
        return out.toString();
    }

    private static ExecutionEntity execution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        if (context == null || context.getExecution() == null) {
            throw new SmsException(
                    "Connector '" + ID + "' must run in a service task of a process instance (no BPMN execution)");
        }
        return context.getExecution();
    }
}
