/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi;

import io.github.kthoms.operaton.connector.edi.connector.EdiConnector;
import io.github.kthoms.operaton.connector.edi.connector.EdiDelegate;
import io.github.kthoms.operaton.connector.edi.internal.ConnectSupport;
import io.github.kthoms.operaton.connector.edi.message.EdiService;
import io.github.kthoms.operaton.connector.edi.message.Settings;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the EDI integration of one engine: the limits, the {@code edi}
 * connector and the {@link EdiDelegate}.
 *
 * <pre>{@code
 * EdiConnectorPlugin edi = new EdiConnectorPlugin();
 * edi.setMaxSegments(10_000);
 * configuration.getProcessEnginePlugins().add(edi);   // next to ConnectProcessEnginePlugin, any order
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${edi}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps one connector instance per JVM, but
 * the {@code edi} connector looks the plugin up in the engine that runs the call, so every engine of a JVM has
 * its own limits; an engine without the plugin gets the default limits. Properties are plain setters for XML
 * configuration. The configuration is validated when the service is first requested, which {@code preInit} does: an
 * invalid limit stops the engine from starting. The configuration is frozen from then on: a setter called after the
 * service was created throws an {@link IllegalStateException}. Thread-safe after configuration. No network access.
 */
public class EdiConnectorPlugin extends AbstractProcessEnginePlugin {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "edi";

    private static final Logger LOG = LoggerFactory.getLogger(EdiConnectorPlugin.class);

    private long maxDocumentBytes = Settings.DEFAULT_MAX_DOCUMENT_BYTES;
    private int maxSegments = Settings.DEFAULT_MAX_SEGMENTS;
    private int maxErrors = Settings.DEFAULT_MAX_ERRORS;
    private int maxElementsPerSegment = Settings.DEFAULT_MAX_ELEMENTS_PER_SEGMENT;
    private boolean registerDelegateBean = true;

    private EdiService service;
    private EdiDelegate delegate;

    /** The largest document accepted as input or produced as output in bytes; default 10 MiB. */
    public synchronized void setMaxDocumentBytes(long maxDocumentBytes) {
        checkNotFrozen();
        this.maxDocumentBytes = maxDocumentBytes;
    }

    /** The largest number of segments read from or written to one document; default 100000. */
    public synchronized void setMaxSegments(int maxSegments) {
        checkNotFrozen();
        this.maxSegments = maxSegments;
    }

    /** The largest number of validation errors listed in a result; default 100. The error count is always complete. */
    public synchronized void setMaxErrors(int maxErrors) {
        checkNotFrozen();
        this.maxErrors = maxErrors;
    }

    /**
     * The largest number of data elements and components one segment of a read document may hold; default 1000. A
     * document with more fails with a data error.
     */
    public synchronized void setMaxElementsPerSegment(int maxElementsPerSegment) {
        checkNotFrozen();
        this.maxElementsPerSegment = maxElementsPerSegment;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring).
     */
    public synchronized void setRegisterDelegateBean(boolean registerDelegateBean) {
        checkNotFrozen();
        this.registerDelegateBean = registerDelegateBean;
    }

    /**
     * The configured service; created and validated on first use.
     *
     * @throws IllegalArgumentException when a limit is invalid (the plugin stays unfrozen, so the configuration can be
     *     corrected)
     */
    public synchronized EdiService getService() {
        if (service == null) {
            service = new EdiService(new Settings(maxDocumentBytes, maxSegments, maxErrors, maxElementsPerSegment));
        }
        return service;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link EdiDelegate}. */
    public synchronized EdiDelegate getDelegate() {
        if (delegate == null) {
            delegate = new EdiDelegate(getService());
        }
        return delegate;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getService();
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare a bean '{}' of type {} there",
                        DELEGATE_BEAN,
                        EdiDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(DELEGATE_BEAN, getDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        if (!ConnectSupport.available()) {
            LOG.info("Operaton Connect is not on the class path: the {} connector is not available", EdiConnector.ID);
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The EDI connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), getDelegate() or the engine start");
        }
    }
}
