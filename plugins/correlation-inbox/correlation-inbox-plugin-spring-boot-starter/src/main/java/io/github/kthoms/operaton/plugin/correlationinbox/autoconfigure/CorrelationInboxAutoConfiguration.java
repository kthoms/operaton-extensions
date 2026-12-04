/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox.autoconfigure;

import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationInbox;
import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationInboxPlugin;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers a {@link CorrelationInboxPlugin} configured from {@code operaton.extensions.plugin.correlation-inbox.*}
 * (Operaton's Spring Boot starter adds every {@link ProcessEnginePlugin} bean to the engine) and exposes a
 * {@link CorrelationInbox} bean for the engine.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({ProcessEnginePlugin.class, CorrelationInboxPlugin.class})
@ConditionalOnProperty(prefix = CorrelationInboxProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(CorrelationInboxProperties.class)
public class CorrelationInboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CorrelationInboxPlugin correlationInboxPlugin(CorrelationInboxProperties properties) {
        CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
        plugin.setInitialDelay(properties.getInitialDelay());
        plugin.setBackoffMultiplier(properties.getBackoffMultiplier());
        plugin.setMaxDelay(properties.getMaxDelay());
        plugin.setMaxAttempts(properties.getMaxAttempts());
        plugin.setDefaultTtl(properties.getDefaultTtl());
        plugin.setJobRetries(properties.getJobRetries());
        plugin.setCreateTable(properties.getCreateTable());
        return plugin;
    }

    @Bean
    @ConditionalOnBean(ProcessEngine.class)
    @ConditionalOnMissingBean
    public CorrelationInbox correlationInbox(ProcessEngine processEngine) {
        return new CorrelationInbox(processEngine);
    }
}
