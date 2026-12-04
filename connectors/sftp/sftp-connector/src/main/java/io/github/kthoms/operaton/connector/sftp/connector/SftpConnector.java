/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.connector;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one SFTP operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class SftpConnector extends AbstractConnector<SftpRequest, SftpResponse> {

    private final SftpAction action;

    SftpConnector(SftpAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public SftpRequest createRequest() {
        return new SftpRequest(this);
    }

    @Override
    public SftpResponse execute(SftpRequest request) {
        AbstractRequestInvocation<SftpConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new SftpResponse(result);
        } catch (SftpConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new SftpConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
