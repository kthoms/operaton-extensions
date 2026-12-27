/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags.spring;

import io.github.kthoms.operaton.plugin.featureflags.ContextAttributes;
import io.github.kthoms.operaton.plugin.featureflags.FeatureFlagsPlugin;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.plugin.feature-flags.*}; they only map onto the plugin's
 * settings, which the plugin validates (CFG-2).
 */
@ConfigurationProperties(prefix = FeatureFlagsProperties.PREFIX)
public class FeatureFlagsProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.plugin.feature-flags";

    /** Whether the plugin is registered; off by default, the application opts in. */
    private boolean enabled = false;

    /** OpenFeature domain of the engine's client. */
    private String domain = FeatureFlagsPlugin.DEFAULT_DOMAIN;

    /** Names of process variables that become attributes of the evaluation context. */
    private List<String> contextVariables = new ArrayList<>();

    /** What of the built-in evaluation context attributes goes to the provider: all, hashed or none. */
    private ContextAttributes contextAttributes = ContextAttributes.ALL;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = domain;
    }

    public List<String> getContextVariables() {
        return contextVariables;
    }

    public void setContextVariables(List<String> contextVariables) {
        this.contextVariables = contextVariables;
    }

    public ContextAttributes getContextAttributes() {
        return contextAttributes;
    }

    public void setContextAttributes(ContextAttributes contextAttributes) {
        this.contextAttributes = contextAttributes;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the
     * plugin's.
     *
     * @return the plugin
     */
    public FeatureFlagsPlugin toPlugin() {
        FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
        plugin.setDomain(domain);
        plugin.setContextVariables(contextVariables);
        plugin.setContextAttributes(contextAttributes);
        return plugin;
    }
}
