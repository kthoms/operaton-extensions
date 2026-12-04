/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.connect;

import io.github.kthoms.operaton.connector.a2a.A2aException;
import io.github.kthoms.operaton.connector.a2a.A2aOperation;
import io.github.kthoms.operaton.connector.a2a.A2aPlugin;
import java.util.List;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequestInterceptor;
import org.operaton.connect.spi.ConnectorResponse;

/**
 * The {@code a2a} connector. Connect creates one instance and shares it between all executions; it
 * holds no state besides the request interceptors and finds the connections through the engine the
 * task runs in ({@link A2aPlugin}), so it is thread-safe. The input {@code operation} selects what it
 * does.
 */
public class A2aConnector extends AbstractConnector<A2aConnectorRequest, A2aConnectorResponse> {

    public A2aConnector() {
        super(A2aConnectorProvider.CONNECTOR_ID);
    }

    @Override
    public A2aConnectorRequest createRequest() {
        return new A2aConnectorRequest(this);
    }

    @Override
    public ConnectorResponse execute(A2aConnectorRequest request) {
        Invocation invocation = new Invocation(request, requestInterceptors);
        try {
            return (ConnectorResponse) invocation.proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new A2aException("a2a failed: " + e.getMessage(), e);
        }
    }

    /** Runs the operation in the current engine context. */
    protected A2aConnectorResponse invoke(A2aConnectorRequest request) {
        ProcessEngineConfigurationImpl configuration = currentConfiguration();
        ExecutionEntity execution = currentExecution();
        A2aOperation operation =
                A2aOperation.from(request.getRequestParameters().get(A2aOperation.OPERATION));
        return new A2aConnectorResponse(
                operation.execute(request.getRequestParameters(), A2aPlugin.serviceOf(configuration), execution));
    }

    private static ProcessEngineConfigurationImpl currentConfiguration() {
        try {
            return Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new A2aException("No process engine is active; the a2a connector runs inside a service task", e);
        }
    }

    private static ExecutionEntity currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private final class Invocation extends AbstractRequestInvocation<A2aConnectorRequest> {

        Invocation(A2aConnectorRequest request, List<ConnectorRequestInterceptor> interceptors) {
            super(request, request, interceptors);
        }

        @Override
        public Object invokeTarget() {
            return invoke(target);
        }
    }
}
