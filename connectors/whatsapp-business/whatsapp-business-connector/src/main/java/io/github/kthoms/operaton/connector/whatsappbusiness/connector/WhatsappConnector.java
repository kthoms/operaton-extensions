/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.connector;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappAccount;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappActions;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessException;
import io.github.kthoms.operaton.connector.whatsappbusiness.internal.DefaultIdempotencyKey;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code whatsapp-business-send} connector. Stateless apart from its interceptors, so the single instance that the
 * Connect SPI hands to every service task is safe under the job executor.
 */
public final class WhatsappConnector extends AbstractConnector<WhatsappRequest, WhatsappResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "whatsapp-business-send";

    WhatsappConnector() {
        super(ID);
    }

    /**
     * The parameters with the default idempotency key of the step that runs the connector when the model gives none, see
     * {@link DefaultIdempotencyKey}. Outside a process step there is none and the call has no key.
     */
    private static Map<String, Object> withDefaultKey(WhatsappAccount account, Map<String, Object> parameters) {
        if (parameters.get("idempotencyKey") != null) {
            return parameters;
        }
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        if (context == null || context.getExecution() == null) {
            return parameters;
        }
        Map<String, Object> withKey = new HashMap<>(parameters);
        withKey.put("idempotencyKey", account.idempotencyKeys().of(context.getExecution()));
        return withKey;
    }

    @Override
    public WhatsappRequest createRequest() {
        return new WhatsappRequest(this);
    }

    @Override
    public WhatsappResponse execute(WhatsappRequest request) {
        AbstractRequestInvocation<WhatsappConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        WhatsappAccount account = WhatsappAccount.current();
                        return WhatsappActions.execute(
                                account, withDefaultKey(account, request.getRequestParameters()), true, Set.of());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new WhatsappResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new WhatsappBusinessException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
