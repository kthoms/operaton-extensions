/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.connector;

import io.github.kthoms.operaton.connector.amqp.broker.AmqpBrokers;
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
 * The {@code amqp-publish} connector. Registered through {@code META-INF/services} (see
 * {@link AmqpPublishConnectorProvider}); the engine's connect plugin creates one shared instance, so this class is
 * thread-safe. The brokers are set with {@link #setBrokers(AmqpBrokers)}, which the {@code AmqpConnectorPlugin} and
 * the Spring Boot starter do; without them every request fails.
 */
public class AmqpPublishConnector extends AbstractConnector<AmqpPublishRequest, AmqpPublishResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>amqp-publish</operaton:connectorId>}. */
    public static final String ID = "amqp-publish";

    private static final Set<String> KNOWN_PARAMETERS = Set.copyOf(PublishAction.PARAMETERS);

    private volatile AmqpBrokers brokers;

    public AmqpPublishConnector() {
        super(ID);
    }

    /** Sets the brokers the connector publishes to. The connector does not close them. */
    public void setBrokers(AmqpBrokers brokers) {
        this.brokers = brokers;
    }

    @Override
    public AmqpPublishRequest createRequest() {
        return new AmqpPublishRequest(this);
    }

    @Override
    public AmqpPublishResponse execute(AmqpPublishRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        for (String name : parameters.keySet()) {
            if (!KNOWN_PARAMETERS.contains(name)) {
                throw new ConnectorRequestException(
                        "Unknown parameter '%s' for connector '%s'; known: %s".formatted(name, ID, KNOWN_PARAMETERS));
            }
        }
        AmqpBrokers configured = brokers;
        if (configured == null) {
            throw new ConnectorRequestException(
                    "No AMQP broker configured for connector '%s': register the AmqpConnectorPlugin or use the Spring Boot starter with operaton.extensions.connector.amqp.brokers.<name>.*"
                            .formatted(ID));
        }
        Invocation invocation = new Invocation(configured, parameters, request, requestInterceptors);
        try {
            return new AmqpPublishResponse((PublishAction.Outcome) invocation.proceed());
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
        private final AmqpBrokers brokers;

        Invocation(
                AmqpBrokers brokers,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.brokers = brokers;
        }

        @Override
        public Object invokeTarget() {
            return PublishAction.execute(brokers, target, currentExecution());
        }
    }
}
