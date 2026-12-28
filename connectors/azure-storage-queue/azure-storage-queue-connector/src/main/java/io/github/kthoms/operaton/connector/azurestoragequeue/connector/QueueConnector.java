/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.connector;

import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * One connector of this extension ({@code azure-storage-queue-send}, {@code -receive}, {@code -peek}, {@code -delete}),
 * registered through {@code META-INF/services} (see {@link QueueConnectorProviders}). The engine's connect plugin creates one
 * shared instance per id, so this class is stateless and thread-safe; the connections come from the {@link
 * QueueConnectionRegistry} of the engine that runs the task.
 */
final class QueueConnector extends AbstractConnector<QueueRequest, QueueResponse> {

    private final Operation operation;

    QueueConnector(Operation operation) {
        super(operation.id());
        this.operation = operation;
    }

    @Override
    public QueueRequest createRequest() {
        return new QueueRequest(this);
    }

    @Override
    public QueueResponse execute(QueueRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(operation, parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = (Map<String, Object>) invocation.proceed();
            return new QueueResponse(response);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException("Connector '%s' failed".formatted(connectorId), e);
        }
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {

        private final Operation operation;

        Invocation(
                Operation operation,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.operation = operation;
        }

        @Override
        public Object invokeTarget() {
            return operation.run(QueueConnectionRegistry.current(), target);
        }
    }
}
