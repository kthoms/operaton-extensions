/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.connector;

import io.github.kthoms.operaton.connector.nats.server.NatsServers;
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
 * Base of the NATS connectors. Registered through {@code META-INF/services}; the engine's connect plugin creates one
 * shared instance of each, so subclasses are thread-safe. The servers are set with
 * {@link #setServers(NatsServers)}, which the {@code NatsConnectorPlugin} and the Spring Boot starter do; without them
 * every request fails.
 */
public abstract class AbstractNatsConnector extends AbstractConnector<NatsRequest, NatsResponse> {

    private final Set<String> knownParameters;
    private volatile NatsServers servers;

    AbstractNatsConnector(String id, List<String> knownParameters) {
        super(id);
        this.knownParameters = Set.copyOf(knownParameters);
    }

    /** Sets the servers the connector uses. The connector does not close them. */
    public void setServers(NatsServers servers) {
        this.servers = servers;
    }

    /** Does the work; the result becomes the response parameters. */
    abstract Map<String, Object> invoke(
            NatsServers servers, Map<String, Object> parameters, DelegateExecution execution);

    @Override
    public NatsRequest createRequest() {
        return new NatsRequest(this);
    }

    @Override
    public NatsResponse execute(NatsRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        for (String name : parameters.keySet()) {
            if (!knownParameters.contains(name)) {
                throw new ConnectorRequestException("Unknown parameter '%s' for connector '%s'; known: %s"
                        .formatted(name, getId(), knownParameters));
            }
        }
        NatsServers configured = servers;
        if (configured == null) {
            throw new ConnectorRequestException(
                    "No NATS server configured for connector '%s': register the NatsConnectorPlugin or use the Spring Boot starter"
                            .formatted(getId()));
        }
        Invocation invocation = new Invocation(configured, this, parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outcome = (Map<String, Object>) invocation.proceed();
            return new NatsResponse(outcome);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // the incident shows the kind of failure; the library's text stays in the cause, for the log
            throw new ConnectorRequestException(
                    "Connector '%s' failed: %s".formatted(getId(), e.getClass().getSimpleName()), e);
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final NatsServers servers;
        private final AbstractNatsConnector connector;

        Invocation(
                NatsServers servers,
                AbstractNatsConnector connector,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.servers = servers;
            this.connector = connector;
        }

        @Override
        public Object invokeTarget() {
            return connector.invoke(servers, target, currentExecution());
        }
    }
}
