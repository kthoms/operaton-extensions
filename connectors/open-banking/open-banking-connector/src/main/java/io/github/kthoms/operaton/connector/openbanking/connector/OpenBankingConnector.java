/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.connector;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.CallContext;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.util.Map;
import java.util.Set;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Open Banking operation. Stateless apart from its interceptors, so the single instance that the
 * Connect SPI hands to every service task is safe under the job executor.
 */
public final class OpenBankingConnector extends AbstractConnector<OpenBankingRequest, OpenBankingResponse> {

    private final OpenBankingAction action;

    OpenBankingConnector(OpenBankingAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public OpenBankingRequest createRequest() {
        return new OpenBankingRequest(this);
    }

    @Override
    public OpenBankingResponse execute(OpenBankingRequest request) {
        AbstractRequestInvocation<OpenBankingConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        OpenBankingRegistry registry = OpenBankingRegistry.current();
                        return action.execute(
                                registry,
                                request.getRequestParameters(),
                                Set.of(),
                                CallContext.fromEngine(registry.passes()));
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new OpenBankingResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new OpenBankingException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
