/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.spring;

import io.github.kthoms.operaton.connector.solr.SolrConnectionProperties;
import io.github.kthoms.operaton.connector.solr.SolrPlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.solr.*}; they only map onto the plugin's
 * settings, which the plugin validates (CFG-2). Add one field per plugin setting, with the
 * plugin's default, and copy it in {@link #toPlugin()}.
 */
@ConfigurationProperties(prefix = SolrProperties.PREFIX)
public class SolrProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.solr";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /**
     * The Solr connections by name ({@code connections.<name>.base-url}, {@code .collection}, {@code .username},
     * {@code .password}, ...); a call that names none uses "default", or the only one. Validated when the engine
     * starts: an invalid connection fails the startup.
     */
    private Map<String, SolrConnectionProperties> connections = new LinkedHashMap<>();

    public Map<String, SolrConnectionProperties> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, SolrConnectionProperties> connections) {
        this.connections = connections;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the
     * plugin's.
     *
     * @return the plugin
     */
    public SolrPlugin toPlugin() {
        SolrPlugin plugin = new SolrPlugin();
        plugin.setConnections(connections);
        return plugin;
    }
}
