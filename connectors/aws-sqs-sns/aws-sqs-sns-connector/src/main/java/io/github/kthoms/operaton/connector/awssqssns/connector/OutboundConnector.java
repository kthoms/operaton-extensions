/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.connector;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SendOutcome;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SnsPublishAction;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SqsSendAction;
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
 * The {@code sqs-send} and {@code sns-publish} connectors, registered through {@code META-INF/services} (see {@link
 * SqsSendConnectorProvider} and {@link SnsPublishConnectorProvider}). The engine's connect plugin creates one shared
 * instance of each, so this class is stateless and thread-safe; the connections come from the {@link
 * AwsConnectionRegistry} of the engine that runs the task.
 */
public final class OutboundConnector extends AbstractConnector<OutboundRequest, OutboundResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>sqs-send</operaton:connectorId>}. */
    public static final String SQS_SEND = SqsSendAction.ID;

    /** The connector id used in BPMN: {@code <operaton:connectorId>sns-publish</operaton:connectorId>}. */
    public static final String SNS_PUBLISH = SnsPublishAction.ID;

    private final boolean sqs;

    OutboundConnector(String id) {
        super(id);
        this.sqs = SQS_SEND.equals(id);
    }

    @Override
    public OutboundRequest createRequest() {
        return new OutboundRequest(this);
    }

    @Override
    public OutboundResponse execute(OutboundRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(sqs, parameters, request, requestInterceptors);
        try {
            SendOutcome outcome = (SendOutcome) invocation.proceed();
            return new OutboundResponse(sqs ? "queueUrl" : "topicArn", outcome);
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
        private final boolean sqs;

        Invocation(
                boolean sqs,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.sqs = sqs;
        }

        @Override
        public Object invokeTarget() {
            AwsConnectionRegistry registry = AwsConnectionRegistry.current();
            return sqs
                    ? SqsSendAction.execute(registry, target, currentExecution(), true)
                    : SnsPublishAction.execute(registry, target, currentExecution(), true);
        }
    }
}
