/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.connector;

import io.github.kthoms.operaton.connector.ical.IcalConnectorPlugin;
import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import io.github.kthoms.operaton.connector.ical.operation.IcalAction;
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
 * The {@code ical} connector. Registered through {@code META-INF/services} (see
 * {@link IcalConnectorProvider}); the Operaton Connect SPI keeps one instance of it per JVM, so this class is
 * thread-safe and holds no configuration. Every call uses the {@link IcalService} of the
 * {@link IcalConnectorPlugin} registered with the engine that runs the call, so two engines in one JVM keep
 * their own settings. An engine without the plugin gets the default settings (a warning says so, once).
 */
public class IcalConnector extends AbstractConnector<IcalRequest, IcalResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>ical</operaton:connectorId>}. */
    public static final String ID = "ical";

    private static final Logger LOG = LoggerFactory.getLogger(IcalConnector.class);

    /** Created on first use, not when the class loads: a configuration that the service refuses fails the call with an {@link IcalOperationException}, not the class initialisation. */
    private static volatile IcalService defaults;

    private final AtomicBoolean warnedAboutDefaults = new AtomicBoolean();

    public IcalConnector() {
        super(ID);
    }

    /** The service of the plugin of the engine that executes the current command; the defaults without a plugin. */
    IcalService service() {
        ProcessEngineConfigurationImpl configuration = null;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            LOG.debug("No engine command is running; using the default iCalendar settings", e);
        }
        if (configuration != null) {
            IcalConnectorPlugin plugin = find(configuration.getProcessEnginePlugins());
            if (plugin != null) {
                return plugin.getService();
            }
        }
        if (warnedAboutDefaults.compareAndSet(false, true)) {
            LOG.warn(
                    "No IcalConnectorPlugin is registered with the process engine: the '{}' connector uses the default settings",
                    ID);
        }
        return defaults();
    }

    private static IcalService defaults() {
        IcalService service = defaults;
        if (service == null) {
            synchronized (IcalConnector.class) {
                service = defaults;
                if (service == null) {
                    service = IcalService.withDefaults();
                    defaults = service;
                }
            }
        }
        return service;
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static IcalConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof IcalConnectorPlugin ical) {
                return ical;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                IcalConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    @Override
    public IcalRequest createRequest() {
        return new IcalRequest(this);
    }

    @Override
    public IcalResponse execute(IcalRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(service(), parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new IcalResponse(outputs);
        } catch (IcalOperationException e) {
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
        private final IcalService service;

        Invocation(
                IcalService service,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
        }

        @Override
        public Object invokeTarget() {
            return IcalAction.execute(service, target, currentExecution());
        }
    }
}
