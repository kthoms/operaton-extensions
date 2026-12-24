/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.connector;

import io.github.kthoms.operaton.connector.einvoice.EInvoiceConnectorPlugin;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceOperationException;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceService;
import io.github.kthoms.operaton.connector.einvoice.operation.EInvoiceAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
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
 * The {@code e-invoice} connector (the shape of {@code connectors/iso20022}; an extension may not depend on another). Registered through {@code META-INF/services} (see
 * {@link EInvoiceConnectorProvider}); the Operaton Connect SPI keeps one instance of it per JVM, so this class is
 * thread-safe and holds no configuration. Every call uses the {@link EInvoiceService} of the
 * {@link EInvoiceConnectorPlugin} registered with the engine that runs the call, so two engines in one JVM keep
 * their own limits. An engine without the plugin gets the default limits (a warning says so, once).
 */
public class EInvoiceConnector extends AbstractConnector<EInvoiceRequest, EInvoiceResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>e-invoice</operaton:connectorId>}. */
    public static final String ID = "e-invoice";

    private static final Logger LOG = LoggerFactory.getLogger(EInvoiceConnector.class);

    private static final EInvoiceService DEFAULTS = EInvoiceService.withDefaults();

    private final AtomicBoolean warnedAboutDefaults = new AtomicBoolean();

    public EInvoiceConnector() {
        super(ID);
    }

    /** The service of the plugin of the engine that executes the current command; the defaults without a plugin. */
    private EInvoiceService service() {
        ProcessEngineConfigurationImpl configuration = null;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            LOG.debug("No engine command is running; using the default E-Invoice limits", e);
        }
        if (configuration != null) {
            EInvoiceConnectorPlugin plugin = find(configuration.getProcessEnginePlugins());
            if (plugin != null) {
                return plugin.getService();
            }
        }
        if (warnedAboutDefaults.compareAndSet(false, true)) {
            LOG.warn(
                    "No EInvoiceConnectorPlugin is registered with the process engine: the '{}' connector uses the default limits",
                    ID);
        }
        return DEFAULTS;
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static EInvoiceConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof EInvoiceConnectorPlugin einvoice) {
                return einvoice;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                EInvoiceConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    @Override
    public EInvoiceRequest createRequest() {
        return new EInvoiceRequest(this);
    }

    @Override
    public EInvoiceResponse execute(EInvoiceRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(service(), parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new EInvoiceResponse(outputs);
        } catch (EInvoiceOperationException e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(ID, e.getMessage()), e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException(
                    "Connector '%s' failed (%s)".formatted(ID, e.getClass().getSimpleName()), e);
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final EInvoiceService service;

        Invocation(
                EInvoiceService service,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
        }

        @Override
        public Object invokeTarget() {
            return EInvoiceAction.execute(service, target, currentExecution());
        }
    }
}
