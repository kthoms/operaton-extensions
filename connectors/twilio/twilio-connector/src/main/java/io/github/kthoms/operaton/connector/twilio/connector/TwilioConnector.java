/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.connector;

import io.github.kthoms.operaton.connector.twilio.TwilioException;
import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * One Twilio operation as an Operaton connector. A failure that the {@code bpmnErrorOn} parameter selects is
 * thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}; every other failure is a {@link
 * TwilioException} that reaches the engine and creates an incident.
 */
public final class TwilioConnector extends AbstractConnector<TwilioRequest, TwilioResponse> {

    private final TwilioAction action;

    TwilioConnector(TwilioAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public TwilioRequest createRequest() {
        return new TwilioRequest(this);
    }

    @Override
    public TwilioResponse execute(TwilioRequest request) {
        AbstractRequestInvocation<TwilioConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new TwilioResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new TwilioException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
