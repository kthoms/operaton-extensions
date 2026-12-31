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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code barcode-encode} and {@code barcode-decode} connectors, one instance per id. Registered through
 * {@code META-INF/services} (see {@link BarcodeEncodeConnectorProvider} and {@link BarcodeDecodeConnectorProvider}); the
 * engine's connect plugin creates one shared instance of each, so this class is thread-safe. It uses a default
 * {@link BarcodeService} (the default limits, created on first use) until the {@code BarcodePlugin} or the Spring Boot
 * starter sets the configured one with {@link #setService(BarcodeService, int)}; the default service is closed when the
 * last call that runs on it has ended. The plugin takes the configured service back when it is closed, and from then
 * on every call fails with an explanation (it never falls back to the default limits). A decoded text over the
 * string-variable-limit is refused unless the call names a {@code textVariable}, see
 * {@link BarcodeAction.Surface#CONNECTOR}.
 */
public class BarcodeConnector extends AbstractConnector<BarcodeRequest, BarcodeResponse> {

    private static final Logger LOG = LoggerFactory.getLogger(BarcodeConnector.class);

    /** The connector id of the encoding: {@code <operaton:connectorId>barcode-encode</operaton:connectorId>}. */
    public static final String ENCODE_ID = "barcode-encode";

    /** The connector id of the decoding: {@code <operaton:connectorId>barcode-decode</operaton:connectorId>}. */
    public static final String DECODE_ID = "barcode-decode";

    private final BarcodeAction.Operation operation;

    /** The configured service, or {@code null} until one is set or after it was taken back. */
    private BarcodeService service;

    private int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** Whether a configured service was taken back: the connector then fails instead of using defaults. */
    private boolean cleared;

    /** The service created for the defaults while no configured one was set; retired when one is set. */
    private BarcodeService defaultService;

    /** The calls that run on the default service right now. */
    private int defaultInFlight;

    /** Whether the default service waits for its last call to end before it is closed. */
    private boolean defaultRetired;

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
     * Sets the service the connector uses and the longest text it lets through as a string variable. The default
     * service, if calls created one, is closed once the calls that run on it have ended.
     *
     * @param stringVariableLimit the longest text a string variable holds, 1 to 4000
     */
    public synchronized void setService(BarcodeService service, int stringVariableLimit) {
        Objects.requireNonNull(service, "service");
        int checkedLimit = LongText.checkLimit(stringVariableLimit);
        if (this.service != null
                && this.service != service
                && (!this.service.settings().equals(service.settings()) || this.stringVariableLimit != checkedLimit)) {
            // the connectors are JVM-wide singletons: a second engine's plugin replaces the limits of the first
            LOG.warn(
                    "Connector '{}' replaces the barcode limits of another engine's plugin ({}, string-variable-limit {})"
                            + " with {} (string-variable-limit {}); the connectors are shared by every engine in the JVM,"
                            + " so the limits of the plugin that started last apply to all of them",
                    getId(),
                    this.service.settings(),
                    this.stringVariableLimit,
                    service.settings(),
                    checkedLimit);
        }
        this.stringVariableLimit = checkedLimit;
        this.service = service;
        this.cleared = false;
        if (defaultService != null) {
            defaultRetired = true;
            closeDefaultServiceIfIdle();
        }
    }

    /**
     * Takes the service back if it is the given one, because it was closed. The connector then refuses every call
     * with an explanation until a service is set again: it does not fall back to the default limits, which may be
     * looser than the configured ones.
     */
    public synchronized void clearService(BarcodeService closed) {
        if (service == closed) {
            service = null;
            cleared = true;
        }
    }

    /** What one call runs on. */
    private record Lease(BarcodeService service, int stringVariableLimit, boolean isDefault) {}

    private synchronized Lease acquire() {
        if (service != null) {
            return new Lease(service, stringVariableLimit, false);
        }
        if (cleared) {
            throw new BarcodeConnectorException(
                    ("The barcode plugin that configured the connector '%s' was closed: the connector does not fall"
                                    + " back to the default limits; start the engine with the barcode plugin again")
                            .formatted(getId()));
        }
        if (defaultService == null) {
            defaultService = new BarcodeService(BarcodeService.Settings.defaults());
            defaultRetired = false;
        }
        defaultInFlight++;
        return new Lease(defaultService, LongText.DEFAULT_STRING_VARIABLE_LIMIT, true);
    }

    private synchronized void release(Lease lease) {
        if (lease.isDefault()) {
            defaultInFlight--;
            closeDefaultServiceIfIdle();
        }
    }

    private void closeDefaultServiceIfIdle() {
        if (defaultRetired && defaultInFlight == 0 && defaultService != null) {
            defaultService.close();
            defaultService = null;
            defaultRetired = false;
        }
    }

    @Override
    public BarcodeRequest createRequest() {
        return new BarcodeRequest(this);
    }

    @Override
    public BarcodeResponse execute(BarcodeRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Lease lease = null;
        try {
            lease = acquire();
            Invocation invocation = new Invocation(
                    lease.service(), operation, lease.stringVariableLimit(), parameters, request, requestInterceptors);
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
        } finally {
            if (lease != null) {
                release(lease);
            }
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
