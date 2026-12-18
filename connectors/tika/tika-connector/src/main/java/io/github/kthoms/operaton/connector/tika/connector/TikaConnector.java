/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.connector;

import io.github.kthoms.operaton.connector.tika.document.TikaOperationException;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import io.github.kthoms.operaton.connector.tika.internal.LongText;
import io.github.kthoms.operaton.connector.tika.operation.TikaAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * The {@code tika} connector. Registered through {@code META-INF/services} (see {@link TikaConnectorProvider}); the
 * engine's connect plugin creates one shared instance, so this class is thread-safe. It uses a default
 * {@link TikaService} (the default limits, created on first use) until the {@code TikaConnectorPlugin} or the Spring
 * Boot starter sets the configured one with {@link #setService(TikaService, int)}; the plugin takes it back when it
 * is closed. A text over the string-variable-limit is refused unless the call names a {@code textVariable}, see
 * {@link TikaAction.Surface#CONNECTOR}.
 */
public class TikaConnector extends AbstractConnector<TikaRequest, TikaResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>tika</operaton:connectorId>}. */
    public static final String ID = "tika";

    /** The configured service, or {@code null} until one is set (then the defaults are used). */
    private volatile TikaService service;

    private volatile int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The service created for the defaults; closed when a configured one replaces it. */
    private TikaService defaultService;

    public TikaConnector() {
        super(ID);
    }

    /**
     * Sets the service the connector uses and the longest text it lets through as a string variable.
     *
     * @param stringVariableLimit the longest text a string variable holds, 1 to 4000
     */
    public void setService(TikaService service, int stringVariableLimit) {
        Objects.requireNonNull(service, "service");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.service = service;
        closeDefaultService();
    }

    /** Forgets the service if it is the given one, because it was closed; the defaults apply again. */
    public void clearService(TikaService closed) {
        if (service == closed) {
            service = null;
            stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;
        }
    }

    private TikaService service() {
        TikaService configured = service;
        if (configured != null) {
            return configured;
        }
        synchronized (this) {
            if (defaultService == null) {
                defaultService = new TikaService(TikaService.Settings.defaults());
            }
            return defaultService;
        }
    }

    private synchronized void closeDefaultService() {
        if (defaultService != null) {
            defaultService.close();
            defaultService = null;
        }
    }

    @Override
    public TikaRequest createRequest() {
        return new TikaRequest(this);
    }

    @Override
    public TikaResponse execute(TikaRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation =
                new Invocation(service(), stringVariableLimit, parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new TikaResponse(outputs);
        } catch (TikaOperationException e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(ID, e.getMessage()), e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException(
                    "Connector '%s' failed (%s)".formatted(ID, e.getClass().getSimpleName()), e);
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final TikaService service;
        private final int stringVariableLimit;

        Invocation(
                TikaService service,
                int stringVariableLimit,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
            this.stringVariableLimit = stringVariableLimit;
        }

        @Override
        public Object invokeTarget() {
            return TikaAction.execute(
                    service, target, currentExecution(), stringVariableLimit, TikaAction.Surface.CONNECTOR);
        }
    }
}
