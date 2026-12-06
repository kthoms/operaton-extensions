/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.BpmnLintPlugin;
import io.github.kthoms.operaton.plugin.bpmnlint.LintReportListener;
import io.github.kthoms.operaton.plugin.bpmnlint.LintRule;
import io.github.kthoms.operaton.plugin.bpmnlint.Severity;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class BpmnLintAutoConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(BpmnLintAutoConfiguration.class));

    @Test
    void registersThePluginWithTheDefaults() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(BpmnLintPlugin.class);
            BpmnLintPlugin plugin = context.getBean(BpmnLintPlugin.class);
            assertThat(plugin.getSeverities()).isEmpty();
            assertThat(plugin.isFailOnError()).isTrue();
            assertThat(plugin.isFailOnWarning()).isFalse();
            assertThat(plugin.isLoadServiceRules()).isTrue();
            assertThat(plugin.getReportListener()).isNull();
        });
    }

    @Test
    void registersThePluginWithTheBoundProperties() {
        runner.withPropertyValues(
                        "operaton.extensions.plugin.bpmn-lint.severities.history-time-to-live=error",
                        "operaton.extensions.plugin.bpmn-lint.severities.element-name=off",
                        "operaton.extensions.plugin.bpmn-lint.fail-on-error=false",
                        "operaton.extensions.plugin.bpmn-lint.fail-on-warning=true",
                        "operaton.extensions.plugin.bpmn-lint.load-service-rules=false")
                .run(context -> {
                    BpmnLintPlugin plugin = context.getBean(BpmnLintPlugin.class);
                    assertThat(plugin.getSeverities()).isEqualTo("history-time-to-live=error,element-name=off");
                    assertThat(plugin.isFailOnError()).isFalse();
                    assertThat(plugin.isFailOnWarning()).isTrue();
                    assertThat(plugin.isLoadServiceRules()).isFalse();
                    // the settings reach the engine configuration without failing the start
                    plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
                });
    }

    @Test
    void anUnknownRuleIdFailsTheEngineStart() {
        runner.withPropertyValues("operaton.extensions.plugin.bpmn-lint.severities.no-such-rule=error")
                .run(context -> {
                    BpmnLintPlugin plugin = context.getBean(BpmnLintPlugin.class);
                    org.assertj.core.api.Assertions.assertThatThrownBy(
                                    () -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                            .isInstanceOf(IllegalArgumentException.class)
                            .hasMessageContaining("unknown lint rule 'no-such-rule'");
                });
    }

    @Test
    void ruleAndListenerBeansAreAddedToThePlugin() {
        LintRule own = new LintRule() {
            @Override
            public String id() {
                return "own-rule";
            }

            @Override
            public String description() {
                return "test";
            }

            @Override
            public Severity defaultSeverity() {
                return Severity.WARNING;
            }

            @Override
            public void check(BpmnModelInstance model, io.github.kthoms.operaton.plugin.bpmnlint.LintContext context) {}
        };
        LintReportListener listener = (name, report) -> {};
        runner.withBean(LintRule.class, () -> own)
                .withBean(LintReportListener.class, () -> listener)
                .withPropertyValues("operaton.extensions.plugin.bpmn-lint.severities.own-rule=error")
                .run(context -> {
                    BpmnLintPlugin plugin = context.getBean(BpmnLintPlugin.class);
                    assertThat(plugin.getReportListener()).isSameAs(listener);
                    // 'own-rule' is only known if the bean was added: the severity above would otherwise fail
                    plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
                });
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues("operaton.extensions.plugin.bpmn-lint.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(BpmnLintPlugin.class));
    }

    @Test
    void backsOffForAUserDefinedPlugin() {
        BpmnLintPlugin own = new BpmnLintPlugin();
        runner.withBean(BpmnLintPlugin.class, () -> own)
                .run(context ->
                        assertThat(context.getBean(BpmnLintPlugin.class)).isSameAs(own));
    }
}
