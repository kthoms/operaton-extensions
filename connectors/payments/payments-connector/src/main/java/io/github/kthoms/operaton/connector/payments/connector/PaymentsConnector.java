/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.connector;

import io.github.kthoms.operaton.connector.payments.PaymentsException;
import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import io.github.kthoms.operaton.connector.payments.internal.PaymentsAction;
import io.github.kthoms.operaton.connector.payments.internal.StoredResults;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one payments operation. Stateless apart from its interceptors, so the single instance that the
 * Connect SPI hands to every service task is safe under the job executor.
 */
public final class PaymentsConnector extends AbstractConnector<PaymentsRequest, PaymentsResponse> {

    /**
     * The results of an operation that can be missing after the provider confirmed it (an unreadable answer, a text over
     * the string-variable-limit). They are always present in the response, as {@code null} when missing, so that an
     * output mapping reading one completes the job instead of failing it with "Unknown property" after the effect
     * happened (ERR-9). A read has none: it fails loudly instead.
     */
    private static final Map<PaymentsAction, List<String>> DOCUMENTED = Map.of(
            PaymentsAction.CREATE, List.of("paymentId", "checkoutUrl", "status", "expiresAt"),
            PaymentsAction.CAPTURE, List.of("captureId", "status"),
            PaymentsAction.CANCEL, List.of("status"),
            PaymentsAction.REFUND, List.of("refundId", "status"));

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
            Map<String, Object> complete = new LinkedHashMap<>(result);
            for (String key : DOCUMENTED.getOrDefault(action, List.of())) {
                complete.putIfAbsent(key, null);
            }
            return new PaymentsResponse(complete);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new PaymentsException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
