/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.connector;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappAccount;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappActions;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessException;
import java.util.Map;
import java.util.Set;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code whatsapp-business-send} connector. Stateless apart from its interceptors, so the single instance that the
 * Connect SPI hands to every service task is safe under the job executor.
 */
public final class WhatsappConnector extends AbstractConnector<WhatsappRequest, WhatsappResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "whatsapp-business-send";

    WhatsappConnector() {
        super(ID);
    }

    @Override
    public WhatsappRequest createRequest() {
        return new WhatsappRequest(this);
    }

    @Override
    public WhatsappResponse execute(WhatsappRequest request) {
        AbstractRequestInvocation<WhatsappConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return WhatsappActions.execute(
                                WhatsappAccount.current(), request.getRequestParameters(), true, Set.of());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new WhatsappResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new WhatsappBusinessException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
