/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.connector;

import io.github.kthoms.operaton.connector.ftp.FtpConnectorException;
import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one FTP operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class FtpConnector extends AbstractConnector<FtpRequest, FtpResponse> {

    private final FtpAction action;

    FtpConnector(FtpAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public FtpRequest createRequest() {
        return new FtpRequest(this);
    }

    @Override
    public FtpResponse execute(FtpRequest request) {
        AbstractRequestInvocation<FtpConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new FtpResponse(result);
        } catch (FtpConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new FtpConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
