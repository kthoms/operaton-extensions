/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import io.github.kthoms.operaton.connector.tika.connector.TikaConnector;
import io.github.kthoms.operaton.connector.tika.connector.TikaDelegate;
import io.github.kthoms.operaton.connector.tika.document.TikaOperationException;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import io.github.kthoms.operaton.connector.tika.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.tika.internal.LongText;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the Tika integration of one engine: the limits, the {@code tika} connector
 * and the {@link TikaDelegate}.
 *
 * <pre>{@code
 * TikaConnectorPlugin tika = new TikaConnectorPlugin();
 * tika.setMaxDocumentBytes(20L * 1024 * 1024);
 * tika.setParseTimeoutMillis(10_000);
 * configuration.getProcessEnginePlugins().add(tika);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${tika}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide registry,
 * so the {@code tika} connector uses the service of the <em>last</em> plugin that was started in the JVM; use one
 * plugin per JVM. Properties are plain setters for XML configuration (text and primitive types). The configuration is
 * validated when the service is first requested, which {@code preInit} does: an invalid limit stops the engine from
 * starting. The configuration is frozen from then on: a setter called after the service was created throws an
 * {@link IllegalStateException}. The service owns parse threads: {@link #close()} stops them (the Spring Boot starter
 * calls it when the context closes; a plain engine may call it after the engine is closed, and the threads are
 * daemon threads that end 30 seconds after their last parse in any case). Thread-safe after configuration.
 */
public class TikaConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "tika";

    /** Default {@code stringVariableLimit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(TikaConnectorPlugin.class);

    private long maxDocumentBytes = TikaService.Settings.DEFAULT_MAX_DOCUMENT_BYTES;
    private int maxTextLength = TikaService.Settings.DEFAULT_MAX_TEXT_LENGTH;
    private long parseTimeoutMillis = TikaService.Settings.DEFAULT_PARSE_TIMEOUT_MILLIS;
    private int maxConcurrentParses = TikaService.Settings.DEFAULT_MAX_CONCURRENT_PARSES;
    private int maxMetadataEntries = TikaService.Settings.DEFAULT_MAX_METADATA_ENTRIES;
    private int maxMetadataValueLength = TikaService.Settings.DEFAULT_MAX_METADATA_VALUE_LENGTH;
    private int maxMetadataValues = TikaService.Settings.DEFAULT_MAX_METADATA_VALUES;
    private long maxUnpackedBytes = TikaService.Settings.DEFAULT_MAX_UNPACKED_BYTES;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean registerDelegateBean = true;

    private TikaService service;
    private TikaDelegate delegate;
    private boolean wired;

    /** The largest document accepted as input in bytes; default 50 MiB. */
    public synchronized void setMaxDocumentBytes(long maxDocumentBytes) {
        checkNotFrozen();
        this.maxDocumentBytes = maxDocumentBytes;
    }

    /** The largest number of characters one text extraction may return; default 1 million. */
    public synchronized void setMaxTextLength(int maxTextLength) {
        checkNotFrozen();
        this.maxTextLength = maxTextLength;
    }

    /** The longest a parse may take in milliseconds; default 30000. */
    public synchronized void setParseTimeoutMillis(long parseTimeoutMillis) {
        checkNotFrozen();
        this.parseTimeoutMillis = parseTimeoutMillis;
    }

    /** The largest number of parses that run at the same time in this engine; default 4, 1 to 1000. */
    public synchronized void setMaxConcurrentParses(int maxConcurrentParses) {
        checkNotFrozen();
        this.maxConcurrentParses = maxConcurrentParses;
    }

    /** The largest number of metadata fields one extraction may return; default 500. */
    public synchronized void setMaxMetadataEntries(int maxMetadataEntries) {
        checkNotFrozen();
        this.maxMetadataEntries = maxMetadataEntries;
    }

    /**
     * The longest value of a metadata field in characters; default 2000. At most 4000 and at most the
     * {@code stringVariableLimit}: a value is mapped to a string variable of its own.
     */
    public synchronized void setMaxMetadataValueLength(int maxMetadataValueLength) {
        checkNotFrozen();
        this.maxMetadataValueLength = maxMetadataValueLength;
    }

    /** The largest number of values of one metadata field; default 100. */
    public synchronized void setMaxMetadataValues(int maxMetadataValues) {
        checkNotFrozen();
        this.maxMetadataValues = maxMetadataValues;
    }

    /**
     * The largest total size in bytes of the parts of an Office Open XML or OpenDocument file after decompression;
     * default 100 MiB.
     */
    public synchronized void setMaxUnpackedBytes(long maxUnpackedBytes) {
        checkNotFrozen();
        this.maxUnpackedBytes = maxUnpackedBytes;
    }

    /**
     * The longest text the {@code tika} delegate stores as a string variable ({@code tikaText}), 1 to 4000; longer
     * text is stored as a JSON object value (needs Spin JSON). The {@code tika} connector refuses a text over it
     * unless the call names a {@code textVariable}, which stores it the same way. Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000 stops the
     * engine at startup.
     */
    public synchronized void setStringVariableLimit(int stringVariableLimit) {
        checkNotFrozen();
        this.stringVariableLimit = stringVariableLimit;
    }

    public synchronized int getStringVariableLimit() {
        return stringVariableLimit;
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
     * @throws IllegalArgumentException when a limit is invalid, or the {@code maxMetadataValueLength} is above the
     *     {@code stringVariableLimit} (the plugin stays unfrozen, so the configuration can be corrected)
     * @throws TikaOperationException when the {@code stringVariableLimit} is outside 1 to 4000
     */
    public synchronized TikaService getService() {
        if (service == null) {
            LongText.checkLimit(stringVariableLimit);
            if (maxMetadataValueLength > stringVariableLimit) {
                throw new IllegalArgumentException("maxMetadataValueLength (" + maxMetadataValueLength
                        + ") must not be above the stringVariableLimit (" + stringVariableLimit
                        + "): a metadata value is mapped to a string variable of its own, which that limit"
                        + " stands for; lower it or raise the limit (at most 4000)");
            }
            service = new TikaService(new TikaService.Settings(
                    maxDocumentBytes,
                    maxTextLength,
                    parseTimeoutMillis,
                    maxConcurrentParses,
                    maxMetadataEntries,
                    maxMetadataValueLength,
                    maxMetadataValues,
                    maxUnpackedBytes));
        }
        return service;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link TikaDelegate}. */
    public synchronized TikaDelegate getDelegate() {
        if (delegate == null) {
            delegate = new TikaDelegate(getService(), stringVariableLimit);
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
                        TikaDelegate.class.getSimpleName());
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
        // after every preInit: the connect plugin (re)loads the connectors in its preInit
        if (ConnectorWiring.available()) {
            ConnectorWiring.wire(getService(), stringVariableLimit);
            synchronized (this) {
                wired = true;
            }
        } else {
            LOG.info("Operaton Connect is not on the class path: the {} connector is not available", TikaConnector.ID);
        }
    }

    /** Stops the parse threads of the service; idempotent. */
    @Override
    public synchronized void close() {
        if (service != null) {
            if (wired) {
                ConnectorWiring.unwire(service);
                wired = false;
            }
            service.close();
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The Tika connector configuration is frozen after the engine started: configure the plugin before"
                            + " getService(), getDelegate() or the engine start");
        }
    }
}
