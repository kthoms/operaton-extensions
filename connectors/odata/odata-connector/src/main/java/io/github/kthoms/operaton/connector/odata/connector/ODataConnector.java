/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.connector;

import io.github.kthoms.operaton.connector.odata.ODataException;
import io.github.kthoms.operaton.connector.odata.ODataRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code odata} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class ODataConnector extends AbstractConnector<ODataRequest, ODataResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "odata";

    ODataConnector() {
        super(ID);
    }

    @Override
    public ODataRequest createRequest() {
        return new ODataRequest(this);
    }

    @Override
    public ODataResponse execute(ODataRequest request) {
        AbstractRequestInvocation<ODataConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return ODataRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new ODataResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ODataException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
