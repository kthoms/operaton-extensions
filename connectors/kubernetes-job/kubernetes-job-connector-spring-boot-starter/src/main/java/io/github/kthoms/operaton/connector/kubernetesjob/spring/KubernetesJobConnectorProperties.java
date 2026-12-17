/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.spring;

import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.kubernetes-job.*}; they only map onto the plugin's configuration
 * ({@link KubernetesJobConfig}, which documents every property). {@code enabled=false} switches the
 * auto-configuration off.
 */
@ConfigurationProperties("operaton.extensions.connector.kubernetes-job")
public class KubernetesJobConnectorProperties extends KubernetesJobConfig {

    private boolean enabled = true;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
