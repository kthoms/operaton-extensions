/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling.connector;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.StripeException;
import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import java.util.Map;
import java.util.Set;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Stripe operation. Stateless apart from its interceptors, so the single instance that the
 * Connect SPI hands to every service task is safe under the job executor.
 */
public final class StripeConnector extends AbstractConnector<StripeRequest, StripeResponse> {

    private final StripeAction action;

    StripeConnector(StripeAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public StripeRequest createRequest() {
        return new StripeRequest(this);
    }

    @Override
    public StripeResponse execute(StripeRequest request) {
        AbstractRequestInvocation<StripeConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(
                                StripeAccountRegistry.current(),
                                request.getRequestParameters(),
                                true,
                                Set.of(),
                                CallContext.fromEngine());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new StripeResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new StripeException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
