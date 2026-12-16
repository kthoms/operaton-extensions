/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.connector;

import io.github.kthoms.operaton.connector.gcs.GcsConnectorException;
import io.github.kthoms.operaton.connector.gcs.internal.GcsAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Google Cloud Storage operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class GcsConnector extends AbstractConnector<GcsRequest, GcsResponse> {

    private final GcsAction action;

    GcsConnector(GcsAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public GcsRequest createRequest() {
        return new GcsRequest(this);
    }

    @Override
    public GcsResponse execute(GcsRequest request) {
        AbstractRequestInvocation<GcsConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new GcsResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new GcsConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
