/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.connector;

import io.github.kthoms.operaton.connector.payments.PaymentsException;
import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import io.github.kthoms.operaton.connector.payments.internal.PaymentsAction;
import io.github.kthoms.operaton.connector.payments.internal.StoredResults;
import java.util.Map;
import java.util.Set;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one payments operation. Stateless apart from its interceptors, so the single instance that the
 * Connect SPI hands to every service task is safe under the job executor.
 */
public final class PaymentsConnector extends AbstractConnector<PaymentsRequest, PaymentsResponse> {

    private final PaymentsAction action;

    PaymentsConnector(PaymentsAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public PaymentsRequest createRequest() {
        return new PaymentsRequest(this);
    }

    @Override
    public PaymentsResponse execute(PaymentsRequest request) {
        AbstractRequestInvocation<PaymentsConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        PaymentsRegistry registry = PaymentsRegistry.current();
                        Map<String, Object> result = action.execute(registry, request.getRequestParameters(), Set.of());
                        // the output mapping stores strings: a text over the limit cannot be stored (see the README)
                        return StoredResults.within(action, result, registry.stringVariableLimit());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new PaymentsResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new PaymentsException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
