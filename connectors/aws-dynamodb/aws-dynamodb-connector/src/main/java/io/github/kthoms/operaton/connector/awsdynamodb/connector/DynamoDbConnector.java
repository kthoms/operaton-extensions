/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.connector;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorException;
import io.github.kthoms.operaton.connector.awsdynamodb.internal.DynamoDbAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one DynamoDB operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class DynamoDbConnector extends AbstractConnector<DynamoDbRequest, DynamoDbResponse> {

    private final DynamoDbAction action;

    DynamoDbConnector(DynamoDbAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public DynamoDbRequest createRequest() {
        return new DynamoDbRequest(this);
    }

    @Override
    public DynamoDbResponse execute(DynamoDbRequest request) {
        AbstractRequestInvocation<DynamoDbConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new DynamoDbResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new DynamoDbConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
