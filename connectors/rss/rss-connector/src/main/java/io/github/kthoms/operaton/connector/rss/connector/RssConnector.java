/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.connector;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import io.github.kthoms.operaton.connector.rss.RssPlugin;
import io.github.kthoms.operaton.connector.rss.feed.FeedService;
import io.github.kthoms.operaton.connector.rss.operation.RssAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code rss-fetch} connector. Registered through {@code META-INF/services} (see {@link RssConnectorProvider});
 * the Operaton Connect SPI keeps one instance of it per JVM, so this class is thread-safe and holds no configuration.
 * Every call uses the {@link FeedService} of the {@link RssPlugin} registered with the engine that runs the call, so
 * two engines in one JVM keep their own settings. An engine without the plugin gets the default settings, which allow
 * no download (a warning says so, once).
 */
public class RssConnector extends AbstractConnector<RssRequest, RssResponse> {

    /** The connector id used in BPMN: {@code <operaton:connectorId>rss-fetch</operaton:connectorId>}. */
    public static final String ID = "rss-fetch";

    private static final Logger LOG = LoggerFactory.getLogger(RssConnector.class);

    /** The service without a plugin, created on first use. */
    private volatile FeedService defaults;

    private final AtomicBoolean warnedAboutDefaults = new AtomicBoolean();

    public RssConnector() {
        super(ID);
    }

    /** The service of the plugin of the engine that executes the current command; the defaults without a plugin. */
    FeedService service() {
        ProcessEngineConfigurationImpl configuration = null;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            LOG.debug("No engine command is running; using the default feed settings", e);
        }
        if (configuration != null) {
            RssPlugin plugin = find(configuration.getProcessEnginePlugins());
            if (plugin != null) {
                return plugin.getService();
            }
        }
        if (warnedAboutDefaults.compareAndSet(false, true)) {
            LOG.warn(
                    "No RssPlugin is registered with the process engine: the '{}' connector uses the default settings, which allow no download",
                    ID);
        }
        FeedService service = defaults;
        if (service == null) {
            synchronized (this) {
                service = defaults;
                if (service == null) {
                    service = FeedService.withDefaults();
                    defaults = service;
                }
            }
        }
        return service;
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static RssPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof RssPlugin rss) {
                return rss;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                RssPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    @Override
    public RssRequest createRequest() {
        return new RssRequest(this);
    }

    @Override
    public RssResponse execute(RssRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        FeedService service = service();
        Invocation invocation = new Invocation(service, parameters, request, requestInterceptors);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputs = (Map<String, Object>) invocation.proceed();
            requireStorableText(outputs, service.settings().stringVariableLimit());
            return new RssResponse(outputs);
        } catch (RssConnectorException e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(ID, e.getMessage()), e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException(
                    "Connector '%s' failed (%s)".formatted(ID, e.getClass().getSimpleName()), e);
        }
    }

    /**
     * Refuses a text output longer than {@code string-variable-limit}: an output mapping stores it as a string
     * variable, which the database cannot hold (the type of a JSON object value would not survive the mapping
     * expression). The delegate stores such text as a JSON object value instead.
     */
    static void requireStorableText(Map<String, Object> outputs, int limit) {
        for (Map.Entry<String, Object> output : outputs.entrySet()) {
            if (output.getValue() instanceof String text && text.length() > limit) {
                throw new RssConnectorException(
                        "The output '%s' has %d characters, more than the string-variable-limit of %d: the connector cannot store longer text; use the rss delegate, which stores it as a JSON object value"
                                .formatted(output.getKey(), text.length(), limit));
            }
        }
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final FeedService service;

        Invocation(
                FeedService service,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.service = service;
        }

        @Override
        public Object invokeTarget() {
            return RssAction.execute(service, target);
        }
    }
}
