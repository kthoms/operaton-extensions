/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.connector;

import io.github.kthoms.operaton.connector.smb.SmbConnectorException;
import io.github.kthoms.operaton.connector.smb.internal.SmbAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one SMB operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class SmbConnector extends AbstractConnector<SmbRequest, SmbResponse> {

    private final SmbAction action;

    SmbConnector(SmbAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public SmbRequest createRequest() {
        return new SmbRequest(this);
    }

    @Override
    public SmbResponse execute(SmbRequest request) {
        AbstractRequestInvocation<SmbConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        action.rejectUnknownParameters(request.getRequestParameters());
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new SmbResponse(result);
        } catch (SmbConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new SmbConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
