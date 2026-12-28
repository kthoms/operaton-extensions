/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.connector;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeRegistry;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Params;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * The {@code eventbridge-put-events} and {@code eventbridge-schedule} connectors, registered through {@code
 * META-INF/services} (see {@link PutEventsConnectorProvider} and {@link ScheduleConnectorProvider}). The engine's connect
 * plugin creates one shared instance of each, so this class is stateless and thread-safe; the settings come from the
 * {@link AwsEventbridgeRegistry} of the engine that runs the task.
 */
public final class OutboundConnector extends AbstractConnector<OutboundRequest, OutboundResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>eventbridge-put-events</operaton:connectorId>}. */
    public static final String PUT_EVENTS = PutEventsAction.ID;

    /** The connector id used in BPMN: {@code <operaton:connectorId>eventbridge-schedule</operaton:connectorId>}. */
    public static final String SCHEDULE = ScheduleAction.ID;

    private final boolean putEvents;

    OutboundConnector(String id) {
        super(id);
        this.putEvents = PUT_EVENTS.equals(id);
    }

    @Override
    public OutboundRequest createRequest() {
        return new OutboundRequest(this);
    }

    @Override
    public OutboundResponse execute(OutboundRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(putEvents, parameters, request, requestInterceptors);
        try {
            return (OutboundResponse) invocation.proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException(
                    "Connector '%s' failed (%s)"
                            .formatted(connectorId, e.getClass().getSimpleName()),
                    e);
        }
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final boolean putEvents;

        Invocation(
                boolean putEvents,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.putEvents = putEvents;
        }

        @Override
        public Object invokeTarget() {
            AwsEventbridgeRegistry registry = AwsEventbridgeRegistry.current();
            Params.rejectForbidden(target.keySet(), putEvents ? PutEventsAction.ID : ScheduleAction.ID);
            return putEvents
                    ? new OutboundResponse(PutEventsAction.execute(registry, target, true))
                    : new OutboundResponse(ScheduleAction.execute(registry, target, true));
        }
    }
}
