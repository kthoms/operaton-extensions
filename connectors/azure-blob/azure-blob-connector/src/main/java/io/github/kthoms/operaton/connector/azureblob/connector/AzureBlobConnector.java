/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.connector;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorException;
import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Azure Blob operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class AzureBlobConnector extends AbstractConnector<AzureBlobRequest, AzureBlobResponse> {

    private final AzureBlobAction action;

    AzureBlobConnector(AzureBlobAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public AzureBlobRequest createRequest() {
        return new AzureBlobRequest(this);
    }

    @Override
    public AzureBlobResponse execute(AzureBlobRequest request) {
        AbstractRequestInvocation<AzureBlobConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new AzureBlobResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new AzureBlobConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
