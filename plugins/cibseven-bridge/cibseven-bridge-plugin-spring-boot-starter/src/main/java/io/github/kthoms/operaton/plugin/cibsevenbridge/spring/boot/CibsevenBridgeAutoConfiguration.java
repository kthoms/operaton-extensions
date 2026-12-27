/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.spring.boot;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runs CIB seven extensions on the Operaton engine of a Spring Boot application.
 *
 * <ul>
 *   <li>A {@link CibsevenBridgePlugin} bean (an Operaton {@code ProcessEnginePlugin}, which Operaton's starter adds to
 *       the engine), unless the application defines its own.
 *   <li>Every bean that is a CIB seven {@code ProcessEnginePlugin} (the plugin bean of a CIB seven extension's own
 *       auto-configuration, or one the application defines) joins the CIB seven plugins of every bridge plugin bean,
 *       after the ones the application listed itself; one listed and defined as a bean runs once
 *       ({@link ForeignPluginBeans}).
 *   <li>With a single engine bean (or a {@code @Primary} one), the CIB seven views of the engine and its services,
 *       for CIB seven code that injects them by type: {@code
 *       org.cibseven.bpm.engine.ProcessEngine}, {@code RuntimeService}, {@code TaskService} and the others, beside
 *       Operaton's beans of the same names' Operaton types.
 * </ul>
 *
 * <p>Off with {@code operaton.extensions.plugin.cibseven-bridge.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({CibsevenBridgePlugin.class, ProcessEngine.class})
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.cibseven-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public class CibsevenBridgeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CibsevenBridgePlugin cibsevenBridgePlugin() {
        return new CibsevenBridgePlugin();
    }

    @Bean
    public static ForeignPluginBeans cibsevenBridgeForeignPluginBeans() {
        return new ForeignPluginBeans();
    }

    /**
     * The CIB seven views of the application's Operaton engine and its services: only when there is one engine bean
     * (or one marked {@code @Primary}); with several, CIB seven code injecting an engine by type could not tell which
     * one it gets, so no CIB seven view is defined and such code fails at startup, naming the missing bean.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnSingleCandidate(ProcessEngine.class)
    static class ForeignEngineBeans {

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.ProcessEngine cibsevenProcessEngine(ProcessEngine processEngine) {
            return Bridge.toForeign(processEngine, org.cibseven.bpm.engine.ProcessEngine.class);
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.RepositoryService cibsevenRepositoryService(
                org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getRepositoryService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.RuntimeService cibsevenRuntimeService(org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getRuntimeService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.TaskService cibsevenTaskService(org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getTaskService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.HistoryService cibsevenHistoryService(org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getHistoryService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.IdentityService cibsevenIdentityService(org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getIdentityService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.ManagementService cibsevenManagementService(
                org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getManagementService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.AuthorizationService cibsevenAuthorizationService(
                org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getAuthorizationService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.FormService cibsevenFormService(org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getFormService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.FilterService cibsevenFilterService(org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getFilterService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.ExternalTaskService cibsevenExternalTaskService(
                org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getExternalTaskService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.CaseService cibsevenCaseService(org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getCaseService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.cibseven.bpm.engine.DecisionService cibsevenDecisionService(org.cibseven.bpm.engine.ProcessEngine engine) {
            return engine.getDecisionService();
        }
    }
}
