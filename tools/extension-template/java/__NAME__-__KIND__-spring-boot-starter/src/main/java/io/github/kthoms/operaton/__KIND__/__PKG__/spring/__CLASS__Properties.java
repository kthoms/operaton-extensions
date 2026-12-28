/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.__KIND__.__PKG__.spring;

import io.github.kthoms.operaton.__KIND__.__PKG__.__CLASS__Plugin;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.__KIND__.__NAME__.*}; they only map onto the plugin's
 * settings, which the plugin validates (CFG-2). Add one field per plugin setting, with the
 * plugin's default, and copy it in {@link #toPlugin()}.
 */
@ConfigurationProperties(prefix = __CLASS__Properties.PREFIX)
public class __CLASS__Properties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.__KIND__.__NAME__";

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
    public __CLASS__Plugin toPlugin() {
        return new __CLASS__Plugin();
    }
}
