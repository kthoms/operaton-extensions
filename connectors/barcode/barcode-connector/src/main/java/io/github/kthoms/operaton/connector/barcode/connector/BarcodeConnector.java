/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.connector;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.internal.LongText;
import io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * The {@code barcode-encode} and {@code barcode-decode} connectors, one instance per id. Registered through
 * {@code META-INF/services} (see {@link BarcodeEncodeConnectorProvider} and {@link BarcodeDecodeConnectorProvider}); the
 * engine's connect plugin creates one shared instance of each, so this class is thread-safe. It uses a default
 * {@link BarcodeService} (the default limits, created on first use) until the {@code BarcodePlugin} or the Spring Boot
 * starter sets the configured one with {@link #setService(BarcodeService, int)}; the plugin takes it back when it is
 * closed. A decoded text over the string-variable-limit is refused unless the call names a {@code textVariable}, see
 * {@link BarcodeAction.Surface#CONNECTOR}.
 */
public class BarcodeConnector extends AbstractConnector<BarcodeRequest, BarcodeResponse> {

    /** The connector id of the encoding: {@code <operaton:connectorId>barcode-encode</operaton:connectorId>}. */
    public static final String ENCODE_ID = "barcode-encode";

    /** The connector id of the decoding: {@code <operaton:connectorId>barcode-decode</operaton:connectorId>}. */
    public static final String DECODE_ID = "barcode-decode";

    private final BarcodeAction.Operation operation;

    /** The configured service, or {@code null} until one is set (then the defaults are used). */
    private volatile BarcodeService service;

    private volatile int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The service created for the defaults; closed when a configured one replaces it. */
    private BarcodeService defaultService;

    /** The connector of an operation; its id is {@link #ENCODE_ID} or {@link #DECODE_ID}. */
    public BarcodeConnector(BarcodeAction.Operation operation) {
        super(Objects.requireNonNull(operation, "operation") == BarcodeAction.Operation.ENCODE ? ENCODE_ID : DECODE_ID);
        this.operation = operation;
    }

    /** The operation of this connector. */
    public BarcodeAction.Operation operation() {
        return operation;
    }

    /**
     * Sets the service the connector uses and the longest text it lets through as a string variable.
     *
     * @param stringVariableLimit the longest text a string variable holds, 1 to 4000
     */
    public void setService(BarcodeService service, int stringVariableLimit) {
        Objects.requireNonNull(service, "service");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.service = service;
        closeDefaultService();
    }

    /** Forgets the service if it is the given one, because it was closed; the defaults apply again. */
    public void clearService(BarcodeService closed) {
        if (service == closed) {
            service = null;
            stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;
        }
    }

    private BarcodeService service() {
        BarcodeService configured = service;
        if (configured != null) {
            return configured;
        }
        synchronized (this) {
            if (defaultService == null) {
                defaultService = new BarcodeService(BarcodeService.Settings.defaults());
            }
            return defaultService;
        }
    }

    private synchronized void closeDefaultService() {
        if (defaultService != null) {
            defaultService.close();
            defaultService = null;
        }
    }

    @Override
    public BarcodeRequest createRequest() {
        return new BarcodeRequest(this);
    }

    @Override
    public BarcodeResponse execute(BarcodeRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation =
                new Invocation(service(), operation, stringVariableLimit, parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new BarcodeResponse(outputs);
        } catch (BarcodeConnectorException e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(getId(), e.getMessage()), e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException(
                    "Connector '%s' failed (%s)".formatted(getId(), e.getClass().getSimpleName()), e);
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final BarcodeService service;
        private final BarcodeAction.Operation operation;
        private final int stringVariableLimit;

        Invocation(
                BarcodeService service,
                BarcodeAction.Operation operation,
                int stringVariableLimit,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
            this.operation = operation;
            this.stringVariableLimit = stringVariableLimit;
        }

        @Override
        public Object invokeTarget() {
            return BarcodeAction.execute(
                    service,
                    operation,
                    target,
                    currentExecution(),
                    stringVariableLimit,
                    BarcodeAction.Surface.CONNECTOR);
        }
    }
}
