/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.connector;

import io.github.kthoms.operaton.connector.telegram.TelegramActions;
import io.github.kthoms.operaton.connector.telegram.TelegramBotRegistry;
import io.github.kthoms.operaton.connector.telegram.TelegramException;
import java.util.Map;
import java.util.Set;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code telegram} connector. Stateless apart from its interceptors, so the single instance that the Connect SPI
 * hands to every service task is safe under the job executor.
 */
public final class TelegramConnector extends AbstractConnector<TelegramRequest, TelegramResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "telegram";

    TelegramConnector() {
        super(ID);
    }

    @Override
    public TelegramRequest createRequest() {
        return new TelegramRequest(this);
    }

    @Override
    public TelegramResponse execute(TelegramRequest request) {
        AbstractRequestInvocation<TelegramConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return TelegramActions.execute(
                                TelegramBotRegistry.current(), request.getRequestParameters(), true, Set.of());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new TelegramResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new TelegramException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
