/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.connect;

import io.github.kthoms.operaton.connector.vault.VaultConnectorException;
import io.github.kthoms.operaton.connector.vault.VaultOperation;
import io.github.kthoms.operaton.connector.vault.VaultRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * One {@code vault-*} connector. Stateless apart from its interceptors, so the single instance that
 * the Connect SPI hands to every service task is safe under the job executor.
 */
public final class VaultConnector extends AbstractConnector<VaultRequest, VaultResponse> {

    private final VaultOperation operation;

    VaultConnector(VaultOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public VaultRequest createRequest() {
        return new VaultRequest(this);
    }

    @Override
    public VaultResponse execute(VaultRequest request) {
        AbstractRequestInvocation<VaultConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return VaultRegistry.current().execute(operation, request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new VaultResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new VaultConnectorException(
                    "Connector '" + operation.connectorId() + "' failed: "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }
}
