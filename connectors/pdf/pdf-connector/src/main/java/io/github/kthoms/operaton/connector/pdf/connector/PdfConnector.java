/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.connector;

import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.operation.PdfAction;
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
 * The {@code pdf} connector. Registered through {@code META-INF/services} (see {@link PdfConnectorProvider}); the
 * engine's connect plugin creates one shared instance, so this class is thread-safe. It uses a default
 * {@link PdfService} (A4, built-in fonts, no named templates, created on first use) until the {@code PdfConnectorPlugin} or the Spring Boot
 * starter sets the configured one with {@link #setService(PdfService)}.
 */
public class PdfConnector extends AbstractConnector<PdfRequest, PdfResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>pdf</operaton:connectorId>}. */
    public static final String ID = "pdf";

    /** The configured service, or {@code null} until one is set (then the defaults are used). */
    private volatile PdfService service;

    /** The service created for the defaults; closed when a configured one replaces it. */
    private PdfService defaultService;

    public PdfConnector() {
        super(ID);
    }

    /**
     * Sets the service the connector uses. The connector keeps it, also after the plugin closed it: later calls then
     * fail with "The PDF service is closed" instead of running under other limits.
     */
    public void setService(PdfService service) {
        this.service = Objects.requireNonNull(service, "service");
        closeDefaultService();
    }

    private PdfService service() {
        PdfService configured = service;
        if (configured != null) {
            return configured;
        }
        synchronized (this) {
            if (defaultService == null) {
                defaultService = PdfService.withDefaults();
            }
            return defaultService;
        }
    }

    /** The default service if one was created and not replaced yet; for tests. */
    synchronized PdfService defaultService() {
        return defaultService;
    }

    private synchronized void closeDefaultService() {
        if (defaultService != null) {
            defaultService.close();
            defaultService = null;
        }
    }

    @Override
    public PdfRequest createRequest() {
        return new PdfRequest(this);
    }

    @Override
    public PdfResponse execute(PdfRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(service(), parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new PdfResponse(outputs);
        } catch (PdfOperationException e) {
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
        private final PdfService service;

        Invocation(
                PdfService service,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
        }

        @Override
        public Object invokeTarget() {
            return PdfAction.execute(service, target, currentExecution());
        }
    }
}
