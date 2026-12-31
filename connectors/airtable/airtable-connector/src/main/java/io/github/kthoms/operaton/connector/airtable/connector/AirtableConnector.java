/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable.connector;

import io.github.kthoms.operaton.connector.airtable.AirtableException;
import io.github.kthoms.operaton.connector.airtable.AirtableRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code airtable} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class AirtableConnector extends AbstractConnector<AirtableRequest, AirtableResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "airtable";

    AirtableConnector() {
        super(ID);
    }

    @Override
    public AirtableRequest createRequest() {
        return new AirtableRequest(this);
    }

    @Override
    public AirtableResponse execute(AirtableRequest request) {
        AbstractRequestInvocation<AirtableConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return AirtableRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new AirtableResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new AirtableException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
