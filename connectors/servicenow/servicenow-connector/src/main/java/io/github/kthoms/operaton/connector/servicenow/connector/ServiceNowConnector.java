/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.connector;

import io.github.kthoms.operaton.connector.servicenow.ServiceNowException;
import io.github.kthoms.operaton.connector.servicenow.ServiceNowRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code servicenow} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class ServiceNowConnector extends AbstractConnector<ServiceNowRequest, ServiceNowResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "servicenow";

    ServiceNowConnector() {
        super(ID);
    }

    @Override
    public ServiceNowRequest createRequest() {
        return new ServiceNowRequest(this);
    }

    @Override
    public ServiceNowResponse execute(ServiceNowRequest request) {
        AbstractRequestInvocation<ServiceNowConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return ServiceNowRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new ServiceNowResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceNowException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
