/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.connector;

import io.github.kthoms.operaton.connector.sms.DeliveryMode;
import io.github.kthoms.operaton.connector.sms.SmsException;
import io.github.kthoms.operaton.connector.sms.SmsMessage;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import io.github.kthoms.operaton.connector.sms.SmsSender;
import io.github.kthoms.operaton.connector.sms.internal.LongText;
import io.github.kthoms.operaton.connector.sms.internal.SmsParams;
import java.util.LinkedHashMap;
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
                        return withoutUnmappableTexts(dispatch, registry.stringVariableLimit());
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
     * which cannot store a text longer than the string-variable-limit. A text of the provider's answer over the
     * limit (the pre-call bound was exceeded by the provider) after the provider accepted the message must not
     * fail the job, whose retry would send the SMS again (ERR-9): its entry stays in the response with the value
     * {@code null} (the same as a result that does not exist yet, for example the message id of a {@code JOB} send;
     * a key that is absent would make an output mapping such as {@code ${messageId}} fail with an unknown
     * identifier), with a WARN naming the SMS, the configuration and the provider message id; the other results are
     * returned as they are.
     */
    private static Map<String, Object> withoutUnmappableTexts(SmsSender.Dispatch dispatch, int limit) {
        Map<String, Object> result = new LinkedHashMap<>(dispatch.toMap());
        result.replaceAll((name, value) -> {
            if (value instanceof String text && text.length() > limit) {
                // the provider accepted the message: the only trace of the omission is this line
                LOG.warn(
                        "SMS {} was accepted by '{}' (provider message id: {}) but its result '{}' has {} characters,"
                                + " more than the string-variable-limit of {} that the output mapping can store;"
                                + " giving '{}' the value null in the response (the job is not failed, its retry would send the"
                                + " SMS again); use the delegate, which stores a longer text as a JSON object value",
                        dispatch.reference(),
                        dispatch.config(),
                        printable(
                                dispatch.result() == null
                                        ? null
                                        : dispatch.result().messageId(),
                                MAX_LOGGED_MESSAGE_ID_LENGTH),
                        name,
                        text.length(),
                        limit,
                        name);
                return null;
            }
            return value;
        });
        return result;
    }

    /** Provider-supplied text for a log line: control and line-separator characters replaced, length capped. */
    static String printable(String text, int maxLength) {
        return LongText.printable(text, maxLength);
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
