/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring.boot;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runs Fluxnova 7 extensions on the Operaton engine of a Spring Boot application.
 *
 * <ul>
 *   <li>A {@link FluxnovaBridgePlugin} bean (an Operaton {@code ProcessEnginePlugin}, which Operaton's starter adds to
 *       the engine), unless the application defines its own.
 *   <li>Every bean that is a Fluxnova 7 {@code ProcessEnginePlugin} (the plugin bean of a Fluxnova 7 extension's own
 *       auto-configuration, or one the application defines) joins the Fluxnova 7 plugins of every bridge plugin bean,
 *       after the ones the application listed itself; one listed and defined as a bean runs once
 *       ({@link ForeignPluginBeans}).
 *   <li>With a single engine bean (or a {@code @Primary} one), the Fluxnova 7 views of the engine and its services,
 *       for Fluxnova 7 code that injects them by type: {@code
 *       org.finos.fluxnova.bpm.engine.ProcessEngine}, {@code RuntimeService}, {@code TaskService} and the others, beside
 *       Operaton's beans of the same names' Operaton types.
 * </ul>
 *
 * <p>Off with {@code operaton.extensions.plugin.fluxnova-bridge.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({FluxnovaBridgePlugin.class, ProcessEngine.class})
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.fluxnova-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public class FluxnovaBridgeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public FluxnovaBridgePlugin fluxnovaBridgePlugin() {
        return new FluxnovaBridgePlugin();
    }

    @Bean
    public static ForeignPluginBeans fluxnovaBridgeForeignPluginBeans() {
        return new ForeignPluginBeans();
    }

    /**
     * The Fluxnova 7 views of the application's Operaton engine and its services: only when there is one engine bean
     * (or one marked {@code @Primary}); with several, Fluxnova 7 code injecting an engine by type could not tell which
     * one it gets, so no Fluxnova 7 view is defined and such code fails at startup, naming the missing bean.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnSingleCandidate(ProcessEngine.class)
    static class ForeignEngineBeans {

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.ProcessEngine fluxnovaProcessEngine(ProcessEngine processEngine) {
            return Bridge.toForeign(processEngine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.RepositoryService fluxnovaRepositoryService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getRepositoryService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.RuntimeService fluxnovaRuntimeService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getRuntimeService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.TaskService fluxnovaTaskService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getTaskService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.HistoryService fluxnovaHistoryService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getHistoryService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.IdentityService fluxnovaIdentityService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getIdentityService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.ManagementService fluxnovaManagementService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getManagementService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.AuthorizationService fluxnovaAuthorizationService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getAuthorizationService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.FormService fluxnovaFormService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getFormService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.FilterService fluxnovaFilterService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getFilterService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.ExternalTaskService fluxnovaExternalTaskService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getExternalTaskService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.CaseService fluxnovaCaseService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getCaseService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.finos.fluxnova.bpm.engine.DecisionService fluxnovaDecisionService(
                org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
            return engine.getDecisionService();
        }
    }
}
