/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.spring;

import io.github.kthoms.operaton.connector.rss.RssPlugin;
import io.github.kthoms.operaton.connector.rss.feed.Settings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Properties {@code operaton.extensions.connector.rss.*}; they only map onto the plugin's settings, which the plugin
 * validates (CFG-2).
 */
@ConfigurationProperties(prefix = RssProperties.PREFIX)
public class RssProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.rss";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The largest feed that is read, 1 byte to 256 MB; a larger one fails the call. */
    private DataSize maxFeedSize = DataSize.ofBytes(Settings.DEFAULT_MAX_FEED_BYTES);

    /** The largest number of entries a feed may have, 1 to 100000; a feed with more fails the call. */
    private int maxEntries = Settings.DEFAULT_MAX_ENTRIES;

    /** The longest wait for a connection to a feed server, at most 10 minutes. */
    private Duration connectTimeout = Settings.DEFAULT_CONNECT_TIMEOUT;

    /** The longest a download takes, from the request to the last byte of the body, redirects included. */
    private Duration requestTimeout = Settings.DEFAULT_REQUEST_TIMEOUT;

    /**
     * The hosts a download may call: exact host names or {@code *.suffix} patterns, each with an optional
     * {@code :port}. Empty switches downloads off.
     */
    private List<String> allowedHosts = new ArrayList<>();

    /** Whether http URLs are accepted next to https. */
    private boolean allowInsecureHttp;

    /** The longest text the delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value. */
    private int stringVariableLimit = Settings.defaults().stringVariableLimit();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public DataSize getMaxFeedSize() {
        return maxFeedSize;
    }

    public void setMaxFeedSize(DataSize maxFeedSize) {
        this.maxFeedSize = maxFeedSize;
    }

    public int getMaxEntries() {
        return maxEntries;
    }

    public void setMaxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public List<String> getAllowedHosts() {
        return allowedHosts;
    }

    public void setAllowedHosts(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the plugin's.
     *
     * @return the plugin
     */
    public RssPlugin toPlugin() {
        RssPlugin plugin = new RssPlugin();
        plugin.setMaxFeedBytes(maxFeedSize.toBytes());
        plugin.setMaxEntries(maxEntries);
        plugin.setConnectTimeoutMillis(connectTimeout.toMillis());
        plugin.setRequestTimeoutMillis(requestTimeout.toMillis());
        plugin.setAllowedHosts(String.join(",", allowedHosts));
        plugin.setAllowInsecureHttp(allowInsecureHttp);
        plugin.setStringVariableLimit(stringVariableLimit);
        return plugin;
    }
}
