/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.connector;

import io.github.kthoms.operaton.connector.hubspot.HubSpotException;
import io.github.kthoms.operaton.connector.hubspot.HubSpotRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code hubspot} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class HubSpotConnector extends AbstractConnector<HubSpotRequest, HubSpotResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "hubspot";

    HubSpotConnector() {
        super(ID);
    }

    @Override
    public HubSpotRequest createRequest() {
        return new HubSpotRequest(this);
    }

    @Override
    public HubSpotResponse execute(HubSpotRequest request) {
        AbstractRequestInvocation<HubSpotConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return HubSpotRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new HubSpotResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new HubSpotException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
