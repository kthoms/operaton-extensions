/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.persistence.deploy.Deployer;

class PluginConfigurationTest {

    @Test
    void preInitAppendsTheDeployerAndKeepsExistingPreDeployers() {
        Deployer existing = deployment -> {};
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setCustomPreDeployers(java.util.List.of(existing));

        new BpmnLintPlugin().preInit(cfg);

        assertThat(cfg.getCustomPreDeployers()).hasSize(2);
        assertThat(cfg.getCustomPreDeployers().get(0)).isSameAs(existing);
        assertThat(cfg.getCustomPreDeployers().get(1)).isInstanceOf(BpmnLintDeployer.class);
    }

    @Test
    void preInitCreatesTheListWhenThereIsNone() {
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();

        new BpmnLintPlugin().preInit(cfg);

        assertThat(cfg.getCustomPreDeployers()).hasSize(1);
    }

    @Test
    void parsesTheSeveritiesText() {
        assertThat(BpmnLintPlugin.parseSeverities(
                        " history-time-to-live = error , element-name=OFF,, user-task-assignment=warn "))
                .containsExactly(
                        java.util.Map.entry("history-time-to-live", Severity.ERROR),
                        java.util.Map.entry("element-name", Severity.OFF),
                        java.util.Map.entry("user-task-assignment", Severity.WARNING));
        assertThat(BpmnLintPlugin.parseSeverities("")).isEmpty();
        assertThat(BpmnLintPlugin.parseSeverities(null)).isEmpty();
    }

    @Test
    void aMalformedOrUnknownSeverityFailsTheEngineStart() {
        BpmnLintPlugin noEquals = new BpmnLintPlugin();
        noEquals.setSeverities("element-name");
        assertThatThrownBy(() -> noEquals.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'element-name' is not of the form rule-id=ERROR|WARNING|OFF");

        BpmnLintPlugin badLevel = new BpmnLintPlugin();
        badLevel.setSeverities("element-name=fatal");
        assertThatThrownBy(() -> badLevel.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown severity 'fatal'");

        BpmnLintPlugin unknownRule = new BpmnLintPlugin();
        unknownRule.setSeverities("nope=error");
        assertThatThrownBy(() -> unknownRule.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown lint rule 'nope'");
    }

    @Test
    void aRuleAddedToThePluginIsKnownToTheSeverityConfiguration() {
        BpmnLintPlugin plugin =
                new BpmnLintPlugin().addRule(new BpmnLinterTest.ProcessRule("extra-rule", Severity.WARNING));
        plugin.setSeverities("extra-rule=off");

        assertThat(plugin.buildLinter().rules()).extracting(LintRule::id).contains("extra-rule");
    }

    @Test
    void theDeployerRecognisesTheEnginesBpmnSuffixes() {
        assertThat(BpmnLintDeployer.isBpmn("order.bpmn")).isTrue();
        assertThat(BpmnLintDeployer.isBpmn("dir/order.bpmn20.xml")).isTrue();
        assertThat(BpmnLintDeployer.isBpmn("ORDER.BPMN")).isTrue();
        assertThat(BpmnLintDeployer.isBpmn("order.dmn")).isFalse();
        assertThat(BpmnLintDeployer.isBpmn("order.bpmn.png")).isFalse();
        assertThat(BpmnLintDeployer.isBpmn(null)).isFalse();
    }
}
