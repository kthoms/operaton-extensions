/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.connector;

import io.github.kthoms.operaton.connector.pagerduty.PagerDutyException;
import io.github.kthoms.operaton.connector.pagerduty.PagerDutyRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code pagerduty} connector. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class PagerDutyConnector extends AbstractConnector<PagerDutyRequest, PagerDutyResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "pagerduty";

    PagerDutyConnector() {
        super(ID);
    }

    @Override
    public PagerDutyRequest createRequest() {
        return new PagerDutyRequest(this);
    }

    @Override
    public PagerDutyResponse execute(PagerDutyRequest request) {
        AbstractRequestInvocation<PagerDutyConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return PagerDutyRegistry.current().execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new PagerDutyResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new PagerDutyException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
