/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.connect;

import io.github.kthoms.operaton.connector.vectorstore.VectorStoreException;
import io.github.kthoms.operaton.connector.vectorstore.VectorStoreOperation;
import io.github.kthoms.operaton.connector.vectorstore.VectorStorePlugin;
import java.util.List;
import java.util.Objects;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequestInterceptor;
import org.operaton.connect.spi.ConnectorResponse;

/**
 * One vector store connector ({@code vector-store-ingest}, {@code vector-store-search} or
 * {@code vector-store-delete}). Connect creates
 * one instance per id and shares it between all executions; it holds no state besides the request
 * interceptors and finds the stores through the engine the task runs in ({@link VectorStorePlugin}), so
 * it is thread-safe.
 */
public class VectorStoreConnector extends AbstractConnector<VectorStoreConnectorRequest, VectorStoreConnectorResponse> {

    private final VectorStoreOperation operation;

    public VectorStoreConnector(VectorStoreOperation operation) {
        super(Objects.requireNonNull(operation, "operation").connectorId());
        this.operation = operation;
    }

    public VectorStoreOperation getOperation() {
        return operation;
    }

    @Override
    public VectorStoreConnectorRequest createRequest() {
        return new VectorStoreConnectorRequest(this);
    }

    @Override
    public ConnectorResponse execute(VectorStoreConnectorRequest request) {
        Invocation invocation = new Invocation(request, requestInterceptors);
        try {
            return (ConnectorResponse) invocation.proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new VectorStoreException(getId() + " failed: " + e.getClass().getSimpleName(), e);
        }
    }

    /** Runs the operation in the current engine context. */
    protected VectorStoreConnectorResponse invoke(VectorStoreConnectorRequest request) {
        ProcessEngineConfigurationImpl configuration = currentConfiguration();
        ExecutionEntity execution = currentExecution();
        return new VectorStoreConnectorResponse(operation.execute(
                request.getRequestParameters(), VectorStorePlugin.serviceOf(configuration), execution, configuration));
    }

    private static ProcessEngineConfigurationImpl currentConfiguration() {
        try {
            return Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new VectorStoreException(
                    "No process engine is active; the vector store connectors run inside a service task", e);
        }
    }

    private static ExecutionEntity currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private final class Invocation extends AbstractRequestInvocation<VectorStoreConnectorRequest> {

        Invocation(VectorStoreConnectorRequest request, List<ConnectorRequestInterceptor> interceptors) {
            super(request, request, interceptors);
        }

        @Override
        public Object invokeTarget() {
            return invoke(target);
        }
    }
}
