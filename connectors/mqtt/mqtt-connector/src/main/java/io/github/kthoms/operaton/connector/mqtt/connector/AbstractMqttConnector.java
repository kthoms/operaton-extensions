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
package io.github.kthoms.operaton.connector.mqtt.connector;

import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * Base of the MQTT connectors. Registered through {@code META-INF/services}; the engine's connect plugin creates one
 * shared instance of each, so subclasses are thread-safe. The brokers are set with
 * {@link #setBrokers(MqttBrokers)}, which the {@code MqttConnectorPlugin} and the Spring Boot starter do; without them
 * every request fails.
 */
public abstract class AbstractMqttConnector extends AbstractConnector<MqttRequest, MqttResponse> {

    private final Set<String> knownParameters;
    private final AtomicReference<MqttBrokers> brokers = new AtomicReference<>();

    AbstractMqttConnector(String id, List<String> knownParameters) {
        super(id);
        this.knownParameters = Set.copyOf(knownParameters);
    }

    /** Sets the brokers the connector uses. The connector does not close them. */
    public void setBrokers(MqttBrokers brokers) {
        this.brokers.set(brokers);
    }

    /**
     * Removes the brokers, but only these: a later plugin may have set its own meanwhile (the connector is shared by
     * the JVM). Later requests fail with "No MQTT broker configured" instead of reaching closed brokers.
     */
    public void clearBrokers(MqttBrokers expected) {
        this.brokers.compareAndSet(expected, null);
    }

    /** Does the work; the result becomes the response parameters. */
    abstract Map<String, Object> invoke(
            MqttBrokers brokers, Map<String, Object> parameters, DelegateExecution execution);

    @Override
    public MqttRequest createRequest() {
        return new MqttRequest(this);
    }

    @Override
    public MqttResponse execute(MqttRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        for (String name : parameters.keySet()) {
            if (!knownParameters.contains(name)) {
                throw new ConnectorRequestException("Unknown parameter '%s' for connector '%s'; known: %s"
                        .formatted(name, getId(), knownParameters));
            }
        }
        MqttBrokers configured = brokers.get();
        if (configured == null) {
            throw new ConnectorRequestException(
                    "No MQTT broker configured for connector '%s': register the MqttConnectorPlugin or use the Spring Boot starter with operaton.extensions.connector.mqtt.brokers"
                            .formatted(getId()));
        }
        Invocation invocation = new Invocation(configured, this, parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outcome = (Map<String, Object>) invocation.proceed();
            return new MqttResponse(outcome);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(getId(), e.getMessage()), e);
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final MqttBrokers brokers;
        private final AbstractMqttConnector connector;

        Invocation(
                MqttBrokers brokers,
                AbstractMqttConnector connector,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.brokers = brokers;
            this.connector = connector;
        }

        @Override
        public Object invokeTarget() {
            return connector.invoke(brokers, target, currentExecution());
        }
    }
}
