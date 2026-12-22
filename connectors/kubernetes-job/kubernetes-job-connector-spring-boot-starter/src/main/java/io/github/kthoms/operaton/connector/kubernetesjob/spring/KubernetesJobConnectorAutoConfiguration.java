/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.spring;

import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the engine plugin that runs the external tasks of the topic {@code kubernetes-job} as Kubernetes Jobs,
 * configured from {@code operaton.extensions.connector.kubernetes-job.*}. Invalid configuration stops the
 * application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(KubernetesJobConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.kubernetes-job", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(KubernetesJobConnectorProperties.class)
public class KubernetesJobConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public KubernetesJobConnectorPlugin kubernetesJobConnectorPlugin(KubernetesJobConnectorProperties properties) {
        // validate now, so that the application refuses to start on an invalid value
        properties.resolve();
        return new KubernetesJobConnectorPlugin(properties);
    }
}
