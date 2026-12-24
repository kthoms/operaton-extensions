/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.spring.boot;

import io.github.kthoms.operaton.plugin.camundabridge.CamundaBridgePlugin;
import io.github.kthoms.operaton.plugin.camundabridge.core.Bridge;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runs Camunda 7 extensions on the Operaton engine of a Spring Boot application.
 *
 * <ul>
 *   <li>A {@link CamundaBridgePlugin} bean (an Operaton {@code ProcessEnginePlugin}, which Operaton's starter adds to
 *       the engine), unless the application defines its own.
 *   <li>Every bean that is a Camunda 7 {@code ProcessEnginePlugin} (the plugin bean of a Camunda 7 extension's own
 *       auto-configuration, or one the application defines) joins the Camunda 7 plugins of every bridge plugin bean,
 *       after the ones the application listed itself; one listed and defined as a bean runs once
 *       ({@link ForeignPluginBeans}).
 *   <li>With a single engine bean (or a {@code @Primary} one), the Camunda 7 views of the engine and its services,
 *       for Camunda 7 code that injects them by type: {@code
 *       org.camunda.bpm.engine.ProcessEngine}, {@code RuntimeService}, {@code TaskService} and the others, beside
 *       Operaton's beans of the same names' Operaton types.
 * </ul>
 *
 * <p>Off with {@code operaton.extensions.plugin.camunda-bridge.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({CamundaBridgePlugin.class, ProcessEngine.class})
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.camunda-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public class CamundaBridgeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CamundaBridgePlugin camundaBridgePlugin() {
        return new CamundaBridgePlugin();
    }

    @Bean
    public static ForeignPluginBeans camundaBridgeForeignPluginBeans() {
        return new ForeignPluginBeans();
    }

    /**
     * The Camunda 7 views of the application's Operaton engine and its services: only when there is one engine bean
     * (or one marked {@code @Primary}); with several, Camunda 7 code injecting an engine by type could not tell which
     * one it gets, so no Camunda 7 view is defined and such code fails at startup, naming the missing bean.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnSingleCandidate(ProcessEngine.class)
    static class ForeignEngineBeans {

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.ProcessEngine camundaProcessEngine(ProcessEngine processEngine) {
            return Bridge.toForeign(processEngine, org.camunda.bpm.engine.ProcessEngine.class);
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.RepositoryService camundaRepositoryService(
                org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getRepositoryService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.RuntimeService camundaRuntimeService(org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getRuntimeService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.TaskService camundaTaskService(org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getTaskService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.HistoryService camundaHistoryService(org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getHistoryService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.IdentityService camundaIdentityService(org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getIdentityService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.ManagementService camundaManagementService(
                org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getManagementService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.AuthorizationService camundaAuthorizationService(
                org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getAuthorizationService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.FormService camundaFormService(org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getFormService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.FilterService camundaFilterService(org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getFilterService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.ExternalTaskService camundaExternalTaskService(
                org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getExternalTaskService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.CaseService camundaCaseService(org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getCaseService();
        }

        @Bean
        @ConditionalOnMissingBean
        org.camunda.bpm.engine.DecisionService camundaDecisionService(org.camunda.bpm.engine.ProcessEngine engine) {
            return engine.getDecisionService();
        }
    }
}
