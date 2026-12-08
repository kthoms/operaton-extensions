/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.connector;

import io.github.kthoms.operaton.connector.ssh.SshConnectorException;
import io.github.kthoms.operaton.connector.ssh.internal.SshExecAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code ssh-exec} connector: runs one command on a configured SSH server. Stateless apart from
 * its interceptors, so the single instance that the Connect SPI hands to every service task is safe
 * under the job executor.
 */
public final class SshExecConnector extends AbstractConnector<SshExecRequest, SshExecResponse> {

    public SshExecConnector() {
        super(SshExecAction.ID);
    }

    @Override
    public SshExecRequest createRequest() {
        return new SshExecRequest(this);
    }

    @Override
    public SshExecResponse execute(SshExecRequest request) {
        AbstractRequestInvocation<SshExecConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        SshExecAction.Outcome outcome = SshExecAction.execute(request.getRequestParameters(), true);
                        outcome.raiseIfUnsuccessful();
                        return outcome.result();
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new SshExecResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new SshConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
