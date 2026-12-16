/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.connector;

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

/**
 * The {@code sms-send} connector. Stateless apart from its interceptors, so the single instance that
 * the Connect SPI hands to every service task is safe under the job executor. It must run in a
 * service task of a process instance, whose id the delivery callbacks are correlated to.
 */
public final class SmsSendConnector extends AbstractConnector<SmsRequest, SmsResponse> {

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
                        SmsSender.Dispatch dispatch =
                                new SmsSender(registry).send(message, SmsParams.deliveryMode(parameters), execution());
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

    private static ExecutionEntity execution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        if (context == null || context.getExecution() == null) {
            throw new SmsException(
                    "Connector '" + ID + "' must run in a service task of a process instance (no BPMN execution)");
        }
        return context.getExecution();
    }
}
