/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.connector;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.internal.RedactedCause;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one WebDAV operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class WebdavConnector extends AbstractConnector<WebdavRequest, WebdavResponse> {

    private final WebdavAction action;

    WebdavConnector(WebdavAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public WebdavRequest createRequest() {
        return new WebdavRequest(this);
    }

    @Override
    public WebdavResponse execute(WebdavRequest request) {
        AbstractRequestInvocation<WebdavConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new WebdavResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // a checked exception of an interceptor: its message is not repeated, it may carry request data
            throw new WebdavConnectorException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")",
                    new RedactedCause(e));
        }
    }
}
