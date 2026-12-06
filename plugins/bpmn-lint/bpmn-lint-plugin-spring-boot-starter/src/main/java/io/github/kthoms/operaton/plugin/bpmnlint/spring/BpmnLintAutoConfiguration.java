/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.spring;

import io.github.kthoms.operaton.plugin.bpmnlint.BpmnLintPlugin;
import io.github.kthoms.operaton.plugin.bpmnlint.LintReportListener;
import io.github.kthoms.operaton.plugin.bpmnlint.LintRule;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link BpmnLintPlugin} as a bean; the Operaton Spring Boot starter adds every
 * {@code ProcessEnginePlugin} bean to the engine. Every {@link LintRule} bean is added to the rules, and a
 * {@link LintReportListener} bean receives the reports. Set {@code operaton.extensions.plugin.bpmn-lint.enabled=false}
 * to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(BpmnLintPlugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.bpmn-lint",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(BpmnLintProperties.class)
public class BpmnLintAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public BpmnLintPlugin bpmnLintPlugin(
            BpmnLintProperties properties,
            ObjectProvider<LintRule> rules,
            ObjectProvider<LintReportListener> listener) {
        BpmnLintPlugin plugin = new BpmnLintPlugin();
        plugin.setSeverities(properties.getSeverities().entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining(",")));
        plugin.setFailOnError(properties.isFailOnError());
        plugin.setFailOnWarning(properties.isFailOnWarning());
        plugin.setLoadServiceRules(properties.isLoadServiceRules());
        rules.orderedStream().forEach(plugin::addRule);
        plugin.setReportListener(listener.getIfAvailable());
        return plugin;
    }
}
