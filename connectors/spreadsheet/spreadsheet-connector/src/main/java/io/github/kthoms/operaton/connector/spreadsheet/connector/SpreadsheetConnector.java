/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.connector;

import io.github.kthoms.operaton.connector.spreadsheet.SpreadsheetConnectorPlugin;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetOperationException;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import io.github.kthoms.operaton.connector.spreadsheet.operation.SpreadsheetAction;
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
 * The {@code spreadsheet} connector. Registered through {@code META-INF/services} (see
 * {@link SpreadsheetConnectorProvider}); the Operaton Connect SPI keeps one instance of it per JVM, so this class is
 * thread-safe and holds no configuration. Every call uses the {@link SpreadsheetService} of the
 * {@link SpreadsheetConnectorPlugin} registered with the engine that runs the call, so two engines in one JVM keep
 * their own limits. An engine without the plugin gets the default limits (a warning says so, once).
 */
public class SpreadsheetConnector extends AbstractConnector<SpreadsheetRequest, SpreadsheetResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>spreadsheet</operaton:connectorId>}. */
    public static final String ID = "spreadsheet";

    private static final Logger LOG = LoggerFactory.getLogger(SpreadsheetConnector.class);

    private static final SpreadsheetService DEFAULTS = SpreadsheetService.withDefaults();

    private final AtomicBoolean warnedAboutDefaults = new AtomicBoolean();

    public SpreadsheetConnector() {
        super(ID);
    }

    /** The service of the plugin of the engine that executes the current command; the defaults without a plugin. */
    private SpreadsheetService service() {
        ProcessEngineConfigurationImpl configuration = null;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            LOG.debug("No engine command is running; using the default spreadsheet limits", e);
        }
        if (configuration != null) {
            SpreadsheetConnectorPlugin plugin = find(configuration.getProcessEnginePlugins());
            if (plugin != null) {
                return plugin.getService();
            }
        }
        if (warnedAboutDefaults.compareAndSet(false, true)) {
            LOG.warn(
                    "No SpreadsheetConnectorPlugin is registered with the process engine: the '{}' connector uses the default limits",
                    ID);
        }
        return DEFAULTS;
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static SpreadsheetConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof SpreadsheetConnectorPlugin spreadsheet) {
                return spreadsheet;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                SpreadsheetConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    @Override
    public SpreadsheetRequest createRequest() {
        return new SpreadsheetRequest(this);
    }

    @Override
    public SpreadsheetResponse execute(SpreadsheetRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(service(), parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new SpreadsheetResponse(outputs);
        } catch (SpreadsheetOperationException e) {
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
        private final SpreadsheetService service;

        Invocation(
                SpreadsheetService service,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
        }

        @Override
        public Object invokeTarget() {
            return SpreadsheetAction.execute(service, target, currentExecution());
        }
    }
}
