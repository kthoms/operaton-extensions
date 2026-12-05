/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connector;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.operation.RedisAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * The {@code redis} connector. Registered through {@code META-INF/services} (see {@link RedisConnectorProvider});
 * the engine's connect plugin creates one shared instance, so this class is thread-safe. The connections are set with
 * {@link #setConnections(RedisConnections)}, which the {@code RedisConnectorPlugin} and the Spring Boot starter do;
 * without them every request fails.
 */
public class RedisConnector extends AbstractConnector<RedisRequest, RedisResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>redis</operaton:connectorId>}. */
    public static final String ID = "redis";

    private static final Set<String> KNOWN_PARAMETERS = Set.copyOf(RedisAction.PARAMETERS);

    private volatile RedisConnections connections;

    public RedisConnector() {
        super(ID);
    }

    /** Sets the connections the connector uses. The connector does not close them. */
    public void setConnections(RedisConnections connections) {
        this.connections = connections;
    }

    @Override
    public RedisRequest createRequest() {
        return new RedisRequest(this);
    }

    @Override
    public RedisResponse execute(RedisRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        for (String name : parameters.keySet()) {
            if (!KNOWN_PARAMETERS.contains(name)) {
                throw new ConnectorRequestException(
                        "Unknown parameter '%s' for connector '%s'; known: %s".formatted(name, ID, KNOWN_PARAMETERS));
            }
        }
        RedisConnections configured = connections;
        if (configured == null) {
            throw new ConnectorRequestException(
                    "No Redis connection configured for connector '%s': register the RedisConnectorPlugin or use the Spring Boot starter with operaton.extensions.connector.redis.connections.<name>.*"
                            .formatted(ID));
        }
        Invocation invocation = new Invocation(configured, parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new RedisResponse(outputs);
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
        private final RedisConnections connections;

        Invocation(
                RedisConnections connections,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.connections = connections;
        }

        @Override
        public Object invokeTarget() {
            return RedisAction.execute(connections, target, currentExecution());
        }
    }
}
