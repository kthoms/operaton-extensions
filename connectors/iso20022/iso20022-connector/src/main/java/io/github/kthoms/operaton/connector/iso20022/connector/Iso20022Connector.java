/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.connector;

import io.github.kthoms.operaton.connector.iso20022.Iso20022ConnectorPlugin;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022OperationException;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022Service;
import io.github.kthoms.operaton.connector.iso20022.operation.Iso20022Action;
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
 * The {@code iso20022} connector (adapted from {@code connectors/spreadsheet}: an extension may not depend on another). Registered through {@code META-INF/services} (see
 * {@link Iso20022ConnectorProvider}); the Operaton Connect SPI keeps one instance of it per JVM, so this class is
 * thread-safe and holds no configuration. Every call uses the {@link Iso20022Service} of the
 * {@link Iso20022ConnectorPlugin} registered with the engine that runs the call, so two engines in one JVM keep
 * their own limits. An engine without the plugin gets the default limits (a warning says so, once).
 */
public class Iso20022Connector extends AbstractConnector<Iso20022Request, Iso20022Response> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>iso20022</operaton:connectorId>}. */
    public static final String ID = "iso20022";

    private static final Logger LOG = LoggerFactory.getLogger(Iso20022Connector.class);

    private static final Iso20022Service DEFAULTS = Iso20022Service.withDefaults();

    private final AtomicBoolean warnedAboutDefaults = new AtomicBoolean();

    public Iso20022Connector() {
        super(ID);
    }

    /** The service of the plugin of the engine that executes the current command; the defaults without a plugin. */
    private Iso20022Service service() {
        ProcessEngineConfigurationImpl configuration = null;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            LOG.debug("No engine command is running; using the default ISO 20022 limits", e);
        }
        if (configuration != null) {
            Iso20022ConnectorPlugin plugin = find(configuration.getProcessEnginePlugins());
            if (plugin != null) {
                return plugin.getService();
            }
        }
        if (warnedAboutDefaults.compareAndSet(false, true)) {
            LOG.warn(
                    "No Iso20022ConnectorPlugin is registered with the process engine: the '{}' connector uses the default limits",
                    ID);
        }
        return DEFAULTS;
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static Iso20022ConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof Iso20022ConnectorPlugin iso) {
                return iso;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                Iso20022ConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    @Override
    public Iso20022Request createRequest() {
        return new Iso20022Request(this);
    }

    @Override
    public Iso20022Response execute(Iso20022Request request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        Invocation invocation = new Invocation(service(), parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            return new Iso20022Response(outputs);
        } catch (Iso20022OperationException e) {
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
        private final Iso20022Service service;

        Invocation(
                Iso20022Service service,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
        }

        @Override
        public Object invokeTarget() {
            return Iso20022Action.execute(service, target, currentExecution());
        }
    }
}
