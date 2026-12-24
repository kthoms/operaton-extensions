/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from connectors/iso20022 (Iso20022Connector.java) of this repository; the names, the parameter set and the exceptions were changed.
 */
package io.github.kthoms.operaton.connector.edi.connector;

import io.github.kthoms.operaton.connector.edi.EdiConnectorPlugin;
import io.github.kthoms.operaton.connector.edi.message.EdiOperationException;
import io.github.kthoms.operaton.connector.edi.message.EdiService;
import io.github.kthoms.operaton.connector.edi.operation.EdiAction;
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
 * The {@code edi} connector (adapted from {@code connectors/spreadsheet}: an extension may not depend on another). Registered through {@code META-INF/services} (see
 * {@link EdiConnectorProvider}); the Operaton Connect SPI keeps one instance of it per JVM, so this class is
 * thread-safe and holds no configuration. Every call uses the {@link EdiService} of the
 * {@link EdiConnectorPlugin} registered with the engine that runs the call, so two engines in one JVM keep
 * their own limits. An engine without the plugin gets the default limits (a warning says so, once).
 */
public class EdiConnector extends AbstractConnector<EdiRequest, EdiResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>edi</operaton:connectorId>}. */
    public static final String ID = "edi";

    private static final Logger LOG = LoggerFactory.getLogger(EdiConnector.class);

    private static final EdiService DEFAULTS = EdiService.withDefaults();

    private final AtomicBoolean warnedAboutDefaults = new AtomicBoolean();

    public EdiConnector() {
        super(ID);
    }

    /** The service of the plugin of the engine that executes the current command; the defaults without a plugin. */
    private EdiService service() {
        ProcessEngineConfigurationImpl configuration = null;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            LOG.debug("No engine command is running; using the default EDI limits", e);
        }
        if (configuration != null) {
            EdiConnectorPlugin plugin = find(configuration.getProcessEnginePlugins());
            if (plugin != null) {
                return plugin.getService();
            }
        }
        if (warnedAboutDefaults.compareAndSet(false, true)) {
            LOG.warn(
                    "No EdiConnectorPlugin is registered with the process engine: the '{}' connector uses the default limits",
                    ID);
        }
        return DEFAULTS;
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static EdiConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof EdiConnectorPlugin edi) {
                return edi;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                EdiConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    @Override
    public EdiRequest createRequest() {
        return new EdiRequest(this);
    }

    @Override
    public EdiResponse execute(EdiRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(service(), parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new EdiResponse(outputs);
        } catch (EdiOperationException e) {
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
        private final EdiService service;

        Invocation(
                EdiService service,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
        }

        @Override
        public Object invokeTarget() {
            return EdiAction.execute(service, target, currentExecution());
        }
    }
}
