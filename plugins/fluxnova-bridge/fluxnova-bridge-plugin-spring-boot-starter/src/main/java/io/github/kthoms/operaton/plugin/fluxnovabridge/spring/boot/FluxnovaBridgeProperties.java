/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring.boot;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.plugin.fluxnova-bridge.*}; they only map onto the plugin's
 * settings, which the plugin validates (CFG-2). Add one field per plugin setting, with the
 * plugin's default, and copy it in {@link #toPlugin()}.
 */
@ConfigurationProperties(prefix = FluxnovaBridgeProperties.PREFIX)
public class FluxnovaBridgeProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.plugin.fluxnova-bridge";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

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
    public FluxnovaBridgePlugin toPlugin() {
        return new FluxnovaBridgePlugin();
    }
}
