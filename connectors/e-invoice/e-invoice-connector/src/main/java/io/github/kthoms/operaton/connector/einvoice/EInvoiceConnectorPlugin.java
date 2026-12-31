/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice;

import io.github.kthoms.operaton.connector.einvoice.connector.EInvoiceConnector;
import io.github.kthoms.operaton.connector.einvoice.connector.EInvoiceDelegate;
import io.github.kthoms.operaton.connector.einvoice.internal.ConnectSupport;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceService;
import io.github.kthoms.operaton.connector.einvoice.invoice.Settings;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the E-Invoice integration of one engine: the limits, the {@code e-invoice}
 * connector and the {@link EInvoiceDelegate}.
 *
 * <pre>{@code
 * EInvoiceConnectorPlugin einvoice = new EInvoiceConnectorPlugin();
 * einvoice.setMaxLines(1_000);
 * configuration.getProcessEnginePlugins().add(einvoice);   // next to ConnectProcessEnginePlugin, any order
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${einvoice}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps one connector instance per JVM, but
 * the {@code e-invoice} connector looks the plugin up in the engine that runs the call, so every engine of a JVM has
 * its own limits; an engine without the plugin gets the default limits. Properties are plain setters for XML
 * configuration. The configuration is validated when the service is first requested, which {@code preInit} does: an
 * invalid limit stops the engine from starting. The configuration is frozen from then on: a setter called after the
 * service was created throws an {@link IllegalStateException}. The service owns parse threads: {@link #close()} stops
 * them (the Spring Boot starter calls it when the context closes; a plain engine may call it after the engine is
 * closed, and the threads are daemon threads that end 30 seconds after their last parse in any case). Thread-safe
 * after configuration. No network access.
 */
public class EInvoiceConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "einvoice";

    private static final Logger LOG = LoggerFactory.getLogger(EInvoiceConnectorPlugin.class);

    private long maxDocumentBytes = Settings.DEFAULT_MAX_DOCUMENT_BYTES;
    private int maxXmlDepth = Settings.DEFAULT_MAX_XML_DEPTH;
    private int maxXmlElements = Settings.DEFAULT_MAX_XML_ELEMENTS;
    private int maxLines = Settings.DEFAULT_MAX_LINES;
    private long parseTimeoutMillis = Settings.DEFAULT_PARSE_TIMEOUT_MILLIS;
    private int maxConcurrentParses = Settings.DEFAULT_MAX_CONCURRENT_PARSES;
    private boolean registerDelegateBean = true;

    private EInvoiceService service;
    private EInvoiceDelegate delegate;

    /** The largest PDF or XML accepted as input or produced as output in bytes; default 20 MiB. */
    public synchronized void setMaxDocumentBytes(long maxDocumentBytes) {
        checkNotFrozen();
        this.maxDocumentBytes = maxDocumentBytes;
    }

    /** The deepest XML element nesting accepted when parsing; default 32, between 4 and 1000. */
    public synchronized void setMaxXmlDepth(int maxXmlDepth) {
        checkNotFrozen();
        this.maxXmlDepth = maxXmlDepth;
    }

    /** The largest number of XML elements accepted when parsing; default 1000000. */
    public synchronized void setMaxXmlElements(int maxXmlElements) {
        checkNotFrozen();
        this.maxXmlElements = maxXmlElements;
    }

    /** The largest number of invoice lines read from a document or written to one; default 10000. */
    public synchronized void setMaxLines(int maxLines) {
        checkNotFrozen();
        this.maxLines = maxLines;
    }

    /**
     * The longest a parse of an untrusted document may take in milliseconds, waiting for a free parse slot included;
     * default 30000. Validated when the service is created: below 1 stops the engine at startup.
     */
    public synchronized void setParseTimeoutMillis(long parseTimeoutMillis) {
        checkNotFrozen();
        this.parseTimeoutMillis = parseTimeoutMillis;
    }

    /**
     * The largest number of parses that run at the same time in this engine; default 4, 1 to 1000.
     * Validated when the service is created: a value outside 1..1000 stops the engine at startup.
     */
    public synchronized void setMaxConcurrentParses(int maxConcurrentParses) {
        checkNotFrozen();
        this.maxConcurrentParses = maxConcurrentParses;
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
    public synchronized EInvoiceService getService() {
        if (service == null) {
            service = new EInvoiceService(new Settings(
                    maxDocumentBytes, maxXmlDepth, maxXmlElements, maxLines, parseTimeoutMillis, maxConcurrentParses));
        }
        return service;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link EInvoiceDelegate}. */
    public synchronized EInvoiceDelegate getDelegate() {
        if (delegate == null) {
            delegate = new EInvoiceDelegate(getService());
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
                        EInvoiceDelegate.class.getSimpleName());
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
                    EInvoiceConnector.ID);
        }
    }

    /** Stops the parse threads of the service; idempotent. */
    @Override
    public synchronized void close() {
        if (service != null) {
            service.close();
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The E-Invoice connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), getDelegate() or the engine start");
        }
    }
}
