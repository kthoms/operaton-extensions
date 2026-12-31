/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.spring;

import io.github.kthoms.operaton.connector.archive.ArchivePlugin;
import io.github.kthoms.operaton.connector.archive.service.ArchiveSettings;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Properties {@code operaton.extensions.connector.archive.*}; they only map onto the plugin's settings, which the
 * plugin validates (CFG-2). The defaults are the plugin's.
 */
@ConfigurationProperties(prefix = ArchiveConnectorProperties.PREFIX)
public class ArchiveConnectorProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.archive";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The largest archive accepted as input. */
    private DataSize maxArchiveSize = DataSize.ofBytes(ArchiveSettings.DEFAULT_MAX_ARCHIVE_BYTES);

    /** The largest number of entries of an archive that is read or created, directories included. */
    private int maxEntries = ArchiveSettings.DEFAULT_MAX_ENTRIES;

    /** The largest uncompressed size of one entry. */
    private DataSize maxEntrySize = DataSize.ofBytes(ArchiveSettings.DEFAULT_MAX_ENTRY_BYTES);

    /** The largest uncompressed size of all entries of one archive. */
    private DataSize maxTotalSize = DataSize.ofBytes(ArchiveSettings.DEFAULT_MAX_TOTAL_BYTES);

    /** The largest ratio of uncompressed to compressed bytes an archive may expand by. */
    private int maxCompressionRatio = ArchiveSettings.DEFAULT_MAX_COMPRESSION_RATIO;

    /** The longest one operation may take, waiting for a free slot included; a bare number is milliseconds. */
    private Duration parseTimeout = Duration.ofMillis(ArchiveSettings.DEFAULT_PARSE_TIMEOUT_MILLIS);

    /** The largest number of operations that run at the same time in this engine, 1 to 1000. */
    private int maxConcurrentParses = ArchiveSettings.DEFAULT_MAX_CONCURRENT_PARSES;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public DataSize getMaxArchiveSize() {
        return maxArchiveSize;
    }

    public void setMaxArchiveSize(DataSize maxArchiveSize) {
        this.maxArchiveSize = maxArchiveSize;
    }

    public int getMaxEntries() {
        return maxEntries;
    }

    public void setMaxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    public DataSize getMaxEntrySize() {
        return maxEntrySize;
    }

    public void setMaxEntrySize(DataSize maxEntrySize) {
        this.maxEntrySize = maxEntrySize;
    }

    public DataSize getMaxTotalSize() {
        return maxTotalSize;
    }

    public void setMaxTotalSize(DataSize maxTotalSize) {
        this.maxTotalSize = maxTotalSize;
    }

    public int getMaxCompressionRatio() {
        return maxCompressionRatio;
    }

    public void setMaxCompressionRatio(int maxCompressionRatio) {
        this.maxCompressionRatio = maxCompressionRatio;
    }

    public Duration getParseTimeout() {
        return parseTimeout;
    }

    public void setParseTimeout(Duration parseTimeout) {
        this.parseTimeout = parseTimeout;
    }

    public int getMaxConcurrentParses() {
        return maxConcurrentParses;
    }

    public void setMaxConcurrentParses(int maxConcurrentParses) {
        this.maxConcurrentParses = maxConcurrentParses;
    }

    /**
     * Maps the properties onto a new plugin. Only a missing size and a missing or non-positive parse timeout fail
     * here; the plugin validates the values (a limit below 1) when the engine starts. The delegates are Spring beans
     * of the auto-configuration, so the plugin does not register them with the engine itself.
     *
     * @return the plugin
     * @throws IllegalArgumentException when a size or the parse timeout is missing, or the parse timeout is not
     *     positive
     */
    public ArchivePlugin toPlugin() {
        ArchivePlugin plugin = new ArchivePlugin();
        plugin.setMaxArchiveBytes(bytes("max-archive-size", maxArchiveSize));
        plugin.setMaxEntries(maxEntries);
        plugin.setMaxEntryBytes(bytes("max-entry-size", maxEntrySize));
        plugin.setMaxTotalBytes(bytes("max-total-size", maxTotalSize));
        plugin.setMaxCompressionRatio(maxCompressionRatio);
        plugin.setParseTimeoutMillis(millis(parseTimeout));
        plugin.setMaxConcurrentParses(maxConcurrentParses);
        plugin.setRegisterDelegateBeans(false);
        return plugin;
    }

    private static long bytes(String property, DataSize size) {
        if (size == null) {
            throw new IllegalArgumentException(PREFIX + "." + property + " must be set");
        }
        return size.toBytes();
    }

    /** The parse timeout in milliseconds; fails naming the property, saturates at {@code Long.MAX_VALUE}. */
    static long millis(Duration timeout) {
        if (timeout == null) {
            throw new IllegalArgumentException(PREFIX + ".parse-timeout must be set");
        }
        // the sign first: a hugely negative Duration must not saturate to "no timeout"
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException(PREFIX + ".parse-timeout must be at least 1 ms, got " + timeout);
        }
        long millis;
        try {
            millis = timeout.toMillis();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
        if (millis < 1) {
            throw new IllegalArgumentException(PREFIX + ".parse-timeout must be at least 1 ms, got " + timeout);
        }
        return millis;
    }
}
