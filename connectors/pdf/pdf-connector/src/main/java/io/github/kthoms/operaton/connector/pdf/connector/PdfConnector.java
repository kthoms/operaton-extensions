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
 * engine's connect plugin creates one shared instance, so this class is thread-safe. It uses the default
 * {@link PdfService} (A4, built-in fonts, no named templates) until the {@code PdfConnectorPlugin} or the Spring Boot
 * starter sets the configured one with {@link #setService(PdfService)}.
 */
public class PdfConnector extends AbstractConnector<PdfRequest, PdfResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>pdf</operaton:connectorId>}. */
    public static final String ID = "pdf";

    private volatile PdfService service = PdfService.withDefaults();

    public PdfConnector() {
        super(ID);
    }

    /** Forgets the service if it is the given one, because it was closed; the defaults apply again. */
    public void clearService(PdfService closed) {
        if (service == closed) {
            service = PdfService.withDefaults();
        }
    }

    /** Sets the service the connector uses. */
    public void setService(PdfService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public PdfRequest createRequest() {
        return new PdfRequest(this);
    }

    @Override
    public PdfResponse execute(PdfRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(service, parameters, request, requestInterceptors);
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
