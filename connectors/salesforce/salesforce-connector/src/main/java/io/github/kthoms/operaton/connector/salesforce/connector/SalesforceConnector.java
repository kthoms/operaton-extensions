/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.connector;

import io.github.kthoms.operaton.connector.salesforce.SalesforceException;
import io.github.kthoms.operaton.connector.salesforce.SalesforceRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code salesforce} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class SalesforceConnector extends AbstractConnector<SalesforceRequest, SalesforceResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "salesforce";

    SalesforceConnector() {
        super(ID);
    }

    @Override
    public SalesforceRequest createRequest() {
        return new SalesforceRequest(this);
    }

    @Override
    public SalesforceResponse execute(SalesforceRequest request) {
        AbstractRequestInvocation<SalesforceConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return SalesforceRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new SalesforceResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new SalesforceException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
