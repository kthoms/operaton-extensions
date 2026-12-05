/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.connector;

import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTargets;
import io.github.kthoms.operaton.connector.cloudevents.outbound.EmitAction;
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
 * The {@code cloudevents} connector. Registered through {@code META-INF/services} (see
 * {@link CloudEventsConnectorProvider}); the engine's connect plugin creates one shared instance, so this class is
 * thread-safe. The targets are set with {@link #setTargets(CloudEventTargets)}, which the
 * {@code CloudEventsConnectorPlugin} and the Spring Boot starter do; without them every request fails.
 */
public class CloudEventsConnector extends AbstractConnector<CloudEventsRequest, CloudEventsResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>cloudevents</operaton:connectorId>}. */
    public static final String ID = "cloudevents";

    private volatile CloudEventTargets targets;

    /** Creates the connector. */
    public CloudEventsConnector() {
        super(ID);
    }

    /** Sets the targets the connector sends to. */
    public void setTargets(CloudEventTargets targets) {
        this.targets = targets;
    }

    @Override
    public CloudEventsRequest createRequest() {
        return new CloudEventsRequest(this);
    }

    @Override
    public CloudEventsResponse execute(CloudEventsRequest request) {
        CloudEventTargets configured = targets;
        if (configured == null) {
            throw new ConnectorRequestException(
                    "No CloudEvents target configured for connector '%s': register the CloudEventsConnectorPlugin or use the Spring Boot starter with operaton.extensions.connector.cloudevents.targets.<name>.url"
                            .formatted(ID));
        }
        Invocation invocation =
                new Invocation(configured, new HashMap<>(request.getRequestParameters()), request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new CloudEventsResponse(outputs);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(ID, e.getMessage()), e);
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final CloudEventTargets targets;

        Invocation(
                CloudEventTargets targets,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.targets = targets;
        }

        @Override
        public Object invokeTarget() {
            return EmitAction.execute(targets, target, currentExecution());
        }
    }
}
