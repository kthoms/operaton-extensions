/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.connector;

import io.github.kthoms.operaton.connector.pushnotifications.PushMessage;
import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException;
import io.github.kthoms.operaton.connector.pushnotifications.PushRegistry;
import io.github.kthoms.operaton.connector.pushnotifications.PushSender;
import io.github.kthoms.operaton.connector.pushnotifications.internal.PushParams;
import java.util.Map;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code push-send} connector. Stateless apart from its interceptors, so the single instance that the Connect SPI
 * hands to every service task is safe under the job executor. It must run in a service task of a process instance.
 */
public final class PushSendConnector extends AbstractConnector<PushRequest, PushResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "push-send";

    PushSendConnector() {
        super(ID);
    }

    @Override
    public PushRequest createRequest() {
        return new PushRequest(this);
    }

    @Override
    public PushResponse execute(PushRequest request) {
        AbstractRequestInvocation<PushSendConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        PushMessage message = PushParams.message(request.getRequestParameters());
                        ExecutionEntity execution = execution();
                        String seed = execution.getProcessInstanceId() + "|" + execution.getActivityId();
                        return new PushSender(PushRegistry.current())
                                .send(message, seed)
                                .toMap();
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new PushResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new PushNotificationsException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }

    private static ExecutionEntity execution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        if (context == null || context.getExecution() == null) {
            throw new PushNotificationsException(
                    "Connector '" + ID + "' must run in a service task of a process instance (no BPMN execution)");
        }
        return context.getExecution();
    }
}
