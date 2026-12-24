/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.connect;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbException;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbOperation;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * An {@code influxdb-*} connector: one instance per operation, with the id {@code
 * influxdb-write}, {@code influxdb-query} or {@code influxdb-delete}. Stateless apart from its
 * interceptors, so the single instance that the Connect SPI hands to every service task is safe
 * under the job executor.
 */
public final class InfluxdbConnector extends AbstractConnector<InfluxdbRequest, InfluxdbResponse> {

    private final InfluxdbOperation operation;

    InfluxdbConnector(InfluxdbOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public InfluxdbRequest createRequest() {
        return new InfluxdbRequest(this);
    }

    @Override
    public InfluxdbResponse execute(InfluxdbRequest request) {
        AbstractRequestInvocation<InfluxdbConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return InfluxdbRegistry.current().execute(operation, request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new InfluxdbResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new InfluxdbException(
                    "Connector '" + operation.connectorId() + "' failed: "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }
}
