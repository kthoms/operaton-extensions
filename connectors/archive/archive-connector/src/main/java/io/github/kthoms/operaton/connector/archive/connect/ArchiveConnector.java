/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.connect;

import io.github.kthoms.operaton.connector.archive.operation.ArchiveAction;
import io.github.kthoms.operaton.connector.archive.operation.ArchiveOperation;
import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import io.github.kthoms.operaton.connector.archive.service.ArchiveService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * An {@code archive-*} connector: one instance per {@link ArchiveOperation}, registered through
 * {@code META-INF/services} (see {@link ArchiveConnectorProviders}); the engine's connect plugin creates one shared
 * instance per id, so this class is thread-safe. It runs on the {@link ArchiveService} that the {@code ArchivePlugin}
 * (or the Spring Boot starter) sets with {@link #setService(ArchiveService)}; without one every call fails, naming the
 * plugin. Inputs and outputs: see {@link ArchiveAction} and the README.
 */
public class ArchiveConnector extends AbstractConnector<ArchiveRequest, ArchiveResponse> {

    private final ArchiveOperation operation;
    private volatile ArchiveService service;

    public ArchiveConnector(ArchiveOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    /** The operation this connector runs. */
    public ArchiveOperation operation() {
        return operation;
    }

    /**
     * Sets the service the connector uses. The connector keeps it, also after the plugin closed it: later calls then
     * fail with "The archive service is closed".
     */
    public void setService(ArchiveService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public ArchiveRequest createRequest() {
        return new ArchiveRequest(this);
    }

    @Override
    public ArchiveResponse execute(ArchiveRequest request) {
        ArchiveService configured = service;
        if (configured == null) {
            throw new ArchiveConnectorException(("The connector '%s' has no archive service: register the"
                            + " ArchivePlugin in the process engine (the Spring Boot starter does)")
                    .formatted(operation.connectorId()));
        }
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(configured, operation, parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new ArchiveResponse(outputs);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ArchiveConnectorException(
                    "Connector '%s' failed (%s)"
                            .formatted(operation.connectorId(), e.getClass().getSimpleName()),
                    e);
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final ArchiveService service;
        private final ArchiveOperation operation;

        Invocation(
                ArchiveService service,
                ArchiveOperation operation,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
            this.operation = operation;
        }

        @Override
        public Object invokeTarget() {
            return ArchiveAction.execute(service, operation, target, currentExecution());
        }
    }
}
