/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet;

import io.github.kthoms.operaton.connector.spreadsheet.connector.SpreadsheetConnector;
import io.github.kthoms.operaton.connector.spreadsheet.connector.SpreadsheetDelegate;
import io.github.kthoms.operaton.connector.spreadsheet.document.Settings;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import io.github.kthoms.operaton.connector.spreadsheet.internal.ConnectSupport;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the spreadsheet integration of one engine: the limits, the
 * {@code spreadsheet} connector and the {@link SpreadsheetDelegate}.
 *
 * <pre>{@code
 * SpreadsheetConnectorPlugin spreadsheet = new SpreadsheetConnectorPlugin();
 * spreadsheet.setMaxRows(10_000);
 * configuration.getProcessEnginePlugins().add(spreadsheet);   // next to ConnectProcessEnginePlugin, any order
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${spreadsheet}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps one connector instance per JVM, but
 * the {@code spreadsheet} connector looks the plugin up in the engine that runs the call, so every engine of a JVM
 * has its own limits; an engine without the plugin gets the default limits. Properties are plain setters for XML
 * configuration. The configuration is validated when the
 * service is first requested, which {@code preInit} does: an invalid limit stops the engine from starting. The
 * configuration is frozen from then on: a setter called after the service was created throws an
 * {@link IllegalStateException}. The service owns parse threads: {@link #close()} stops them (the Spring Boot starter
 * calls it when the context closes; a plain engine may call it after the engine is closed, and the threads are
 * daemon threads that end when idle). Thread-safe after configuration.
 */
public class SpreadsheetConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "spreadsheet";

    private static final Logger LOG = LoggerFactory.getLogger(SpreadsheetConnectorPlugin.class);

    private long maxDocumentBytes = Settings.DEFAULT_MAX_DOCUMENT_BYTES;
    private int maxRows = Settings.DEFAULT_MAX_ROWS;
    private int maxColumns = Settings.DEFAULT_MAX_COLUMNS;
    private int maxCellLength = Settings.DEFAULT_MAX_CELL_LENGTH;
    private long maxUncompressedBytes = Settings.DEFAULT_MAX_UNCOMPRESSED_BYTES;
    private int maxZipEntries = Settings.DEFAULT_MAX_ZIP_ENTRIES;
    private long maxCells = Settings.DEFAULT_MAX_CELLS;
    private long parseTimeoutMillis = Settings.DEFAULT_PARSE_TIMEOUT_MILLIS;
    private int maxConcurrentParses = Settings.DEFAULT_MAX_CONCURRENT_PARSES;
    private boolean registerDelegateBean = true;

    private SpreadsheetService service;
    private SpreadsheetDelegate delegate;

    /** The largest document accepted as input or produced as output in bytes; default 20 MiB. */
    public synchronized void setMaxDocumentBytes(long maxDocumentBytes) {
        checkNotFrozen();
        this.maxDocumentBytes = maxDocumentBytes;
    }

    /** The largest number of data rows read or written; default 100000, at most 1048575 (the header row also fits). */
    public synchronized void setMaxRows(int maxRows) {
        checkNotFrozen();
        this.maxRows = maxRows;
    }

    /** The largest number of columns; default 500, at most 16384. */
    public synchronized void setMaxColumns(int maxColumns) {
        checkNotFrozen();
        this.maxColumns = maxColumns;
    }

    /** The largest number of characters of a text cell; default and at most 32767 (Excel's limit). */
    public synchronized void setMaxCellLength(int maxCellLength) {
        checkNotFrozen();
        this.maxCellLength = maxCellLength;
    }

    /** The largest total size of the parts of an XLSX file after decompression in bytes; default 100 MiB. */
    public synchronized void setMaxUncompressedBytes(long maxUncompressedBytes) {
        checkNotFrozen();
        this.maxUncompressedBytes = maxUncompressedBytes;
    }

    /** The largest number of parts (ZIP entries) of an XLSX file; default 1000. */
    public synchronized void setMaxZipEntries(int maxZipEntries) {
        checkNotFrozen();
        this.maxZipEntries = maxZipEntries;
    }

    /** The largest total number of cells (rows including the header row times columns); default 2000000. */
    public synchronized void setMaxCells(long maxCells) {
        checkNotFrozen();
        this.maxCells = maxCells;
    }

    /**
     * The longest a read may take in milliseconds, waiting for a free parse slot included; longer fails the call and
     * cancels the read. Default 30000, minimum 1.
     */
    public synchronized void setParseTimeoutMillis(long parseTimeoutMillis) {
        checkNotFrozen();
        this.parseTimeoutMillis = parseTimeoutMillis;
    }

    /** The largest number of reads that run at the same time in this engine; default 4, 1 to 1000. */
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
    public synchronized SpreadsheetService getService() {
        if (service == null) {
            service = new SpreadsheetService(new Settings(
                    maxDocumentBytes,
                    maxRows,
                    maxColumns,
                    maxCellLength,
                    maxUncompressedBytes,
                    maxZipEntries,
                    maxCells,
                    parseTimeoutMillis,
                    maxConcurrentParses));
        }
        return service;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link SpreadsheetDelegate}. */
    public synchronized SpreadsheetDelegate getDelegate() {
        if (delegate == null) {
            delegate = new SpreadsheetDelegate(getService());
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
                        SpreadsheetDelegate.class.getSimpleName());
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
                    SpreadsheetConnector.ID);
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
                    "The spreadsheet connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), getDelegate() or the engine start");
        }
    }
}
