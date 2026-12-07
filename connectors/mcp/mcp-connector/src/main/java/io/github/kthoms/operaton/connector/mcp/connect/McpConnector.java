/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.connect;

import io.github.kthoms.operaton.connector.mcp.McpException;
import io.github.kthoms.operaton.connector.mcp.McpOperation;
import io.github.kthoms.operaton.connector.mcp.McpPlugin;
import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequestInterceptor;
import org.operaton.connect.spi.ConnectorResponse;

/**
 * The {@code mcp} connector. Connect creates one instance and shares it between all executions; it holds no
 * state besides the request interceptors and finds the connections through the engine the task runs in
 * ({@link McpPlugin}), so it is thread-safe. The input {@code operation} selects what it does.
 */
public class McpConnector extends AbstractConnector<McpConnectorRequest, McpConnectorResponse> {

    public McpConnector() {
        super(McpConnectorProvider.CONNECTOR_ID);
    }

    @Override
    public McpConnectorRequest createRequest() {
        return new McpConnectorRequest(this);
    }

    @Override
    public ConnectorResponse execute(McpConnectorRequest request) {
        Invocation invocation = new Invocation(request, requestInterceptors);
        try {
            return (ConnectorResponse) invocation.proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new McpException("mcp failed: " + e.getMessage(), e);
        }
    }

    /** Runs the operation in the current engine context. */
    protected McpConnectorResponse invoke(McpConnectorRequest request) {
        ProcessEngineConfigurationImpl configuration = currentConfiguration();
        DelegateExecution execution = currentExecution();
        McpOperation operation =
                McpOperation.from(request.getRequestParameters().get(McpOperation.OPERATION));
        return new McpConnectorResponse(McpOperation.withAllOutputs(
                operation.execute(request.getRequestParameters(), McpPlugin.serviceOf(configuration), execution)));
    }

    /**
     * The engine configuration of the running command. Operaton 2.2 throws an {@link IllegalStateException}
     * outside a command, 2.0 and 2.1 return null; both are reported the same way.
     */
    private static ProcessEngineConfigurationImpl currentConfiguration() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new McpException("No process engine is active; the mcp connector runs inside a service task", e);
        }
        if (configuration == null) {
            throw new McpException("No process engine is active; the mcp connector runs inside a service task");
        }
        return configuration;
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private final class Invocation extends AbstractRequestInvocation<McpConnectorRequest> {

        Invocation(McpConnectorRequest request, List<ConnectorRequestInterceptor> interceptors) {
            super(request, request, interceptors);
        }

        @Override
        public Object invokeTarget() {
            return invoke(target);
        }
    }
}
