/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The plugin configured to convert every {@code .xlsx} resource, with another default time to live. */
class PlainXlsxSuffixEngineTest {

    static XlsxDmnPlugin plugin() {
        XlsxDmnPlugin plugin = new XlsxDmnPlugin();
        plugin.setResourceSuffix(".XLSX");
        plugin.setHistoryTimeToLive("7");
        return plugin;
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> cfg.getProcessEnginePlugins().add(plugin()))
            .closeEngineAfterAllTests()
            .build();

    @Test
    void convertsPlainXlsxResourcesAndAppliesTheConfiguredTimeToLive() {
        ProcessEngine processEngine = engine.getProcessEngine();

        Deployment deployment = processEngine
                .getRepositoryService()
                .createDeployment()
                .addInputStream("rules/discount.xlsx", Workbooks.stream(Workbooks.discountTable()))
                .deploy();

        try {
            assertThat(processEngine.getRepositoryService().getDeploymentResourceNames(deployment.getId()))
                    .containsExactlyInAnyOrder("rules/discount.xlsx", "rules/discount.dmn");
            assertThat(processEngine
                            .getRepositoryService()
                            .createDecisionDefinitionQuery()
                            .singleResult()
                            .getHistoryTimeToLive())
                    .isEqualTo(7);
            Object result = processEngine
                    .getDecisionService()
                    .evaluateDecisionByKey("discount")
                    .variables(
                            Variables.createVariables().putValue("tier", "gold").putValue("amount", 1000))
                    .evaluate()
                    .getSingleResult()
                    .getSingleEntry();
            assertThat(((Number) result).doubleValue()).isEqualTo(0.15);
        } finally {
            processEngine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }
}
