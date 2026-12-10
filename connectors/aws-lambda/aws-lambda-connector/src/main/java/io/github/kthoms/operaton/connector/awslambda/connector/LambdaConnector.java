/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.connector;

import io.github.kthoms.operaton.connector.awslambda.LambdaConnectorException;
import io.github.kthoms.operaton.connector.awslambda.internal.LambdaInvokeAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code lambda-invoke} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class LambdaConnector extends AbstractConnector<LambdaRequest, LambdaResponse> {

    LambdaConnector() {
        super(LambdaInvokeAction.ID);
    }

    @Override
    public LambdaRequest createRequest() {
        return new LambdaRequest(this);
    }

    @Override
    public LambdaResponse execute(LambdaRequest request) {
        AbstractRequestInvocation<LambdaConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return LambdaInvokeAction.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new LambdaResponse(result);
        } catch (RuntimeException e) {
            // includes BpmnError, which the engine routes to a boundary event
            throw e;
        } catch (Exception e) {
            throw new LambdaConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
