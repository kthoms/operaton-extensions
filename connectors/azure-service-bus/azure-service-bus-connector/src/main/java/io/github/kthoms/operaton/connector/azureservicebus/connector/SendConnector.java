/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.connector;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.SendOutcome;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.ServiceBusSendAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * The {@code servicebus-send} connector, registered through {@code META-INF/services} (see {@link
 * SendConnectorProvider}). The engine's connect plugin creates one shared instance, so this class is stateless and
 * thread-safe; the connections come from the {@link AzureConnectionRegistry} of the engine that runs the task.
 */
public final class SendConnector extends AbstractConnector<SendRequest, SendResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>servicebus-send</operaton:connectorId>}. */
    public static final String SERVICEBUS_SEND = ServiceBusSendAction.ID;

    SendConnector() {
        super(SERVICEBUS_SEND);
    }

    @Override
    public SendRequest createRequest() {
        return new SendRequest(this);
    }

    @Override
    public SendResponse execute(SendRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(parameters, request, requestInterceptors);
        try {
            return new SendResponse((SendOutcome) invocation.proceed());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(connectorId, e.getMessage()), e);
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {

        Invocation(
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
        }

        @Override
        public Object invokeTarget() {
            return ServiceBusSendAction.execute(AzureConnectionRegistry.current(), target, currentExecution(), true);
        }
    }
}
