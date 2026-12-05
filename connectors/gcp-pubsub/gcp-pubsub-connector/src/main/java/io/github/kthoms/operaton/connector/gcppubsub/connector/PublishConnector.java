/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.connector;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.PubSubPublishAction;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.SendOutcome;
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
 * The {@code pubsub-publish} connector, registered through {@code META-INF/services} (see {@link
 * PublishConnectorProvider}). The engine's connect plugin creates one shared instance, so this class is stateless and
 * thread-safe; the connections come from the {@link GcpConnectionRegistry} of the engine that runs the task.
 */
public final class PublishConnector extends AbstractConnector<PublishRequest, PublishResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>pubsub-publish</operaton:connectorId>}. */
    public static final String PUBSUB_PUBLISH = PubSubPublishAction.ID;

    PublishConnector() {
        super(PUBSUB_PUBLISH);
    }

    @Override
    public PublishRequest createRequest() {
        return new PublishRequest(this);
    }

    @Override
    public PublishResponse execute(PublishRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(parameters, request, requestInterceptors);
        try {
            return new PublishResponse((SendOutcome) invocation.proceed());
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
            return PubSubPublishAction.execute(GcpConnectionRegistry.current(), target, currentExecution(), true);
        }
    }
}
