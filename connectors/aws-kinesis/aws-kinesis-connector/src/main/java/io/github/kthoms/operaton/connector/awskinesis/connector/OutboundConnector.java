/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.connector;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.outbound.PutRecordAction;
import io.github.kthoms.operaton.connector.awskinesis.outbound.PutRecordsAction;
import io.github.kthoms.operaton.connector.awskinesis.outbound.SendOutcome;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * The {@code kinesis-put-record} and {@code kinesis-put-records} connectors, registered through {@code META-INF/services}
 * (see {@link PutRecordConnectorProvider} and {@link PutRecordsConnectorProvider}). The engine's connect plugin creates
 * one shared instance of each, so this class is stateless and thread-safe; the connections come from the {@link
 * AwsConnectionRegistry} of the engine that runs the task.
 */
public final class OutboundConnector extends AbstractConnector<OutboundRequest, OutboundResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>kinesis-put-record</operaton:connectorId>}. */
    public static final String PUT_RECORD = PutRecordAction.ID;

    /** The connector id used in BPMN: {@code <operaton:connectorId>kinesis-put-records</operaton:connectorId>}. */
    public static final String PUT_RECORDS = PutRecordsAction.ID;

    private final boolean single;

    OutboundConnector(String id) {
        super(id);
        this.single = PUT_RECORD.equals(id);
    }

    @Override
    public OutboundRequest createRequest() {
        return new OutboundRequest(this);
    }

    @Override
    public OutboundResponse execute(OutboundRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(single, parameters, request, requestInterceptors);
        try {
            return new OutboundResponse((SendOutcome) invocation.proceed());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // the message of the cause can quote process data: only its class is named
            throw new ConnectorRequestException(
                    "Connector '%s' failed: %s"
                            .formatted(connectorId, e.getClass().getSimpleName()),
                    e);
        }
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final boolean single;

        Invocation(
                boolean single,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.single = single;
        }

        @Override
        public Object invokeTarget() {
            AwsConnectionRegistry registry = AwsConnectionRegistry.current();
            return single
                    ? PutRecordAction.execute(registry, target, true)
                    : PutRecordsAction.execute(registry, target, true);
        }
    }
}
