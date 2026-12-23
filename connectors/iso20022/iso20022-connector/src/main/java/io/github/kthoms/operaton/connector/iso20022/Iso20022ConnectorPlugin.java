/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022;

import io.github.kthoms.operaton.connector.iso20022.connector.Iso20022Connector;
import io.github.kthoms.operaton.connector.iso20022.connector.Iso20022Delegate;
import io.github.kthoms.operaton.connector.iso20022.internal.ConnectSupport;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022Service;
import io.github.kthoms.operaton.connector.iso20022.message.Settings;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the ISO 20022 integration of one engine: the limits, the {@code iso20022}
 * connector and the {@link Iso20022Delegate}.
 *
 * <pre>{@code
 * Iso20022ConnectorPlugin iso20022 = new Iso20022ConnectorPlugin();
 * iso20022.setMaxEntries(10_000);
 * configuration.getProcessEnginePlugins().add(iso20022);   // next to ConnectProcessEnginePlugin, any order
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${iso20022}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps one connector instance per JVM, but
 * the {@code iso20022} connector looks the plugin up in the engine that runs the call, so every engine of a JVM has
 * its own limits; an engine without the plugin gets the default limits. Properties are plain setters for XML
 * configuration. The configuration is validated when the service is first requested, which {@code preInit} does: an
 * invalid limit stops the engine from starting. The configuration is frozen from then on: a setter called after the
 * service was created throws an {@link IllegalStateException}. Thread-safe after configuration. No network access.
 */
public class Iso20022ConnectorPlugin extends AbstractProcessEnginePlugin {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "iso20022";

    private static final Logger LOG = LoggerFactory.getLogger(Iso20022ConnectorPlugin.class);

    private long maxDocumentBytes = Settings.DEFAULT_MAX_DOCUMENT_BYTES;
    private int maxXmlDepth = Settings.DEFAULT_MAX_XML_DEPTH;
    private int maxXmlElements = Settings.DEFAULT_MAX_XML_ELEMENTS;
    private int maxEntries = Settings.DEFAULT_MAX_ENTRIES;
    private int maxPayments = Settings.DEFAULT_MAX_PAYMENTS;
    private boolean registerDelegateBean = true;

    private Iso20022Service service;
    private Iso20022Delegate delegate;

    /** The largest message accepted as input or produced as output in bytes; default 10 MiB. */
    public synchronized void setMaxDocumentBytes(long maxDocumentBytes) {
        checkNotFrozen();
        this.maxDocumentBytes = maxDocumentBytes;
    }

    /** The deepest element nesting accepted when parsing; default 32, between 4 and 1000. */
    public synchronized void setMaxXmlDepth(int maxXmlDepth) {
        checkNotFrozen();
        this.maxXmlDepth = maxXmlDepth;
    }

    /** The largest number of elements accepted when parsing; default 1000000. */
    public synchronized void setMaxXmlElements(int maxXmlElements) {
        checkNotFrozen();
        this.maxXmlElements = maxXmlElements;
    }

    /** The largest number of entries (transactions) read from a statement or notification; default 50000. */
    public synchronized void setMaxEntries(int maxEntries) {
        checkNotFrozen();
        this.maxEntries = maxEntries;
    }

    /** The largest number of payments or collections written to one message; default 10000. */
    public synchronized void setMaxPayments(int maxPayments) {
        checkNotFrozen();
        this.maxPayments = maxPayments;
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
    public synchronized Iso20022Service getService() {
        if (service == null) {
            service = new Iso20022Service(
                    new Settings(maxDocumentBytes, maxXmlDepth, maxXmlElements, maxEntries, maxPayments));
        }
        return service;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link Iso20022Delegate}. */
    public synchronized Iso20022Delegate getDelegate() {
        if (delegate == null) {
            delegate = new Iso20022Delegate(getService());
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
                        Iso20022Delegate.class.getSimpleName());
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
            LOG.info(
                    "Operaton Connect is not on the class path: the {} connector is not available",
                    Iso20022Connector.ID);
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The ISO 20022 connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), getDelegate() or the engine start");
        }
    }
}
