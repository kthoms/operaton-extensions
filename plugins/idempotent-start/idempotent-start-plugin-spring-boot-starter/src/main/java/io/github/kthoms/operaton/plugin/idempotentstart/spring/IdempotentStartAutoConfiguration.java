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
package io.github.kthoms.operaton.plugin.idempotentstart.spring;

import io.github.kthoms.operaton.plugin.idempotentstart.IdempotentStartPlugin;
import io.github.kthoms.operaton.plugin.idempotentstart.StartRule;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers an {@link IdempotentStartPlugin} configured from {@code operaton.extensions.plugin.idempotent-start.*}
 * (Operaton's Spring Boot starter adds every {@link ProcessEnginePlugin} bean to the engine). An invalid rule
 * (missing pattern or mode, a window that is not positive) fails the application context with the rule's index.
 */
@AutoConfiguration
@ConditionalOnClass({ProcessEnginePlugin.class, IdempotentStartPlugin.class})
@ConditionalOnProperty(prefix = IdempotentStartProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(IdempotentStartProperties.class)
public class IdempotentStartAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public IdempotentStartPlugin idempotentStartPlugin(IdempotentStartProperties properties) {
        IdempotentStartPlugin plugin = new IdempotentStartPlugin();
        for (int i = 0; i < properties.getRules().size(); i++) {
            IdempotentStartProperties.Rule rule = properties.getRules().get(i);
            try {
                plugin.addRule(new StartRule(rule.getPattern(), rule.getMode(), rule.getFinishedWindow()));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        IdempotentStartProperties.PREFIX + ".rules[" + i + "] is invalid: " + e.getMessage(), e);
            }
        }
        plugin.setCreateTable(properties.getCreateTable());
        plugin.setAllowUntrackedKeyChanges(properties.isAllowUntrackedKeyChanges());
        return plugin;
    }
}
