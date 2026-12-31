/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive;

import io.github.kthoms.operaton.connector.archive.delegate.ArchiveCreateDelegate;
import io.github.kthoms.operaton.connector.archive.delegate.ArchiveExtractDelegate;
import io.github.kthoms.operaton.connector.archive.delegate.ArchiveListDelegate;
import io.github.kthoms.operaton.connector.archive.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.archive.service.ArchiveService;
import io.github.kthoms.operaton.connector.archive.service.ArchiveSettings;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the archive integration of one engine: the limits, the {@code archive-create},
 * {@code archive-extract} and {@code archive-list} connectors and their delegates.
 *
 * <pre>{@code
 * ArchivePlugin archive = new ArchivePlugin();
 * archive.setMaxEntries(500);
 * configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
 * configuration.getProcessEnginePlugins().add(archive);
 * }</pre>
 *
 * <p>The delegates are registered as the expression beans {@value #CREATE_BEAN}, {@value #EXTRACT_BEAN} and
 * {@value #LIST_BEAN} on engines that resolve beans from {@code ProcessEngineConfigurationImpl#getBeans()}; Spring
 * applications get the same beans from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide registry,
 * so the connectors use the service of the <em>last</em> plugin that was started in the JVM; use one plugin per JVM.
 * Properties are plain setters for XML configuration ({@code bpm-platform.xml}). The settings are validated when the
 * service is first requested, which {@code preInit} does: an invalid limit stops the engine from starting, and the
 * configuration is frozen from then on (a setter then throws an {@link IllegalStateException}). The service owns
 * worker threads: {@link #close()} stops them (the Spring Boot starter calls it when the context closes; a plain
 * engine may call it after the engine is closed, and the threads are daemon threads that end 30 seconds after their
 * last operation in any case). Thread-safe after configuration.
 */
public class ArchivePlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the {@code archive-create} delegate bean. */
    public static final String CREATE_BEAN = "archiveCreate";

    /** Name of the {@code archive-extract} delegate bean. */
    public static final String EXTRACT_BEAN = "archiveExtract";

    /** Name of the {@code archive-list} delegate bean. */
    public static final String LIST_BEAN = "archiveList";

    private static final Logger LOG = LoggerFactory.getLogger(ArchivePlugin.class);

    private long maxArchiveBytes = ArchiveSettings.DEFAULT_MAX_ARCHIVE_BYTES;
    private int maxEntries = ArchiveSettings.DEFAULT_MAX_ENTRIES;
    private long maxEntryBytes = ArchiveSettings.DEFAULT_MAX_ENTRY_BYTES;
    private long maxTotalBytes = ArchiveSettings.DEFAULT_MAX_TOTAL_BYTES;
    private int maxCompressionRatio = ArchiveSettings.DEFAULT_MAX_COMPRESSION_RATIO;
    private long parseTimeoutMillis = ArchiveSettings.DEFAULT_PARSE_TIMEOUT_MILLIS;
    private int maxConcurrentParses = ArchiveSettings.DEFAULT_MAX_CONCURRENT_PARSES;
    private boolean registerDelegateBeans = true;

    private ArchiveService service;
    private ArchiveCreateDelegate createDelegate;
    private ArchiveExtractDelegate extractDelegate;
    private ArchiveListDelegate listDelegate;

    /** The largest archive accepted as input, in bytes; default 50 MiB. */
    public synchronized void setMaxArchiveBytes(long maxArchiveBytes) {
        checkNotFrozen();
        this.maxArchiveBytes = maxArchiveBytes;
    }

    /** The largest number of entries of an archive that is read or created, directories included; default 1000. */
    public synchronized void setMaxEntries(int maxEntries) {
        checkNotFrozen();
        this.maxEntries = maxEntries;
    }

    /** The largest uncompressed size of one entry, in bytes; default 50 MiB. */
    public synchronized void setMaxEntryBytes(long maxEntryBytes) {
        checkNotFrozen();
        this.maxEntryBytes = maxEntryBytes;
    }

    /** The largest uncompressed size of all entries of one archive, in bytes; default 100 MiB. */
    public synchronized void setMaxTotalBytes(long maxTotalBytes) {
        checkNotFrozen();
        this.maxTotalBytes = maxTotalBytes;
    }

    /** The largest ratio of uncompressed to compressed bytes an archive may expand by; default 100. */
    public synchronized void setMaxCompressionRatio(int maxCompressionRatio) {
        checkNotFrozen();
        this.maxCompressionRatio = maxCompressionRatio;
    }

    /** The longest one operation may take in milliseconds, waiting for a free slot included; default 30000. */
    public synchronized void setParseTimeoutMillis(long parseTimeoutMillis) {
        checkNotFrozen();
        this.parseTimeoutMillis = parseTimeoutMillis;
    }

    /**
     * The largest number of operations that run at the same time in this engine; 1 to 1000, default 4. A value
     * outside the range stops the engine start, naming {@code max-concurrent-parses}.
     */
    public synchronized void setMaxConcurrentParses(int maxConcurrentParses) {
        checkNotFrozen();
        this.maxConcurrentParses = maxConcurrentParses;
    }

    /**
     * Whether {@code preInit} exposes the delegates as expression beans through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring).
     */
    public synchronized void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        checkNotFrozen();
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The configured service; created and validated on first use.
     *
     * @throws IllegalArgumentException when a limit is below 1 (the plugin stays unfrozen, so it can be corrected)
     */
    public synchronized ArchiveService getService() {
        if (service == null) {
            service = new ArchiveService(new ArchiveSettings(
                    maxArchiveBytes,
                    maxEntries,
                    maxEntryBytes,
                    maxTotalBytes,
                    maxCompressionRatio,
                    parseTimeoutMillis,
                    maxConcurrentParses));
        }
        return service;
    }

    /** The {@code archive-create} delegate. */
    public synchronized ArchiveCreateDelegate getCreateDelegate() {
        if (createDelegate == null) {
            createDelegate = new ArchiveCreateDelegate(getService());
        }
        return createDelegate;
    }

    /** The {@code archive-extract} delegate. */
    public synchronized ArchiveExtractDelegate getExtractDelegate() {
        if (extractDelegate == null) {
            extractDelegate = new ArchiveExtractDelegate(getService());
        }
        return extractDelegate;
    }

    /** The {@code archive-list} delegate. */
    public synchronized ArchiveListDelegate getListDelegate() {
        if (listDelegate == null) {
            listDelegate = new ArchiveListDelegate(getService());
        }
        return listDelegate;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getService();
        if (registerDelegateBeans) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the beans '{}', '{}' and"
                                + " '{}' there",
                        CREATE_BEAN,
                        EXTRACT_BEAN,
                        LIST_BEAN);
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(CREATE_BEAN, getCreateDelegate());
                beans.put(EXTRACT_BEAN, getExtractDelegate());
                beans.put(LIST_BEAN, getListDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        // after every preInit: the connect plugin (re)loads the connectors in its preInit
        if (ConnectorWiring.available()) {
            ConnectorWiring.wire(getService());
        } else {
            LOG.info("Operaton Connect is not on the class path: the archive connectors are not available");
        }
    }

    /** Stops the worker threads of the service; idempotent. */
    @Override
    public synchronized void close() {
        if (service != null) {
            service.close();
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The archive connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), a delegate getter or the engine start");
        }
    }
}
