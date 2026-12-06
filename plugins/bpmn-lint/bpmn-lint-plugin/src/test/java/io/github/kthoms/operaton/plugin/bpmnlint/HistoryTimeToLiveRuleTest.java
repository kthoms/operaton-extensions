/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.parse;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.process;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.report;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.xml;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.HistoryTimeToLiveRule;
import org.junit.jupiter.api.Test;

class HistoryTimeToLiveRuleTest {

    private static final String ID = HistoryTimeToLiveRule.ID;

    private static LintReport lint(String processAttributes) {
        return report(ID, parse(xml(process("order", processAttributes, ""))));
    }

    @Test
    void flagsAnExecutableProcessWithoutHistoryTimeToLive() {
        LintReport report = lint("isExecutable=\"true\"");

        assertThat(report.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.elementId()).isEqualTo("order");
            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
            assertThat(finding.message()).contains("operaton:historyTimeToLive");
        });
    }

    @Test
    void flagsABlankValue() {
        assertThat(lint("isExecutable=\"true\" operaton:historyTimeToLive=\" \"")
                        .findings())
                .hasSize(1);
    }

    @Test
    void acceptsADaysValueAnIsoDurationAndAnExpression() {
        for (String value : new String[] {"30", "P30D", "${ttl}"}) {
            assertThat(lint("isExecutable=\"true\" operaton:historyTimeToLive=\"" + value + "\"")
                            .findings())
                    .as(value)
                    .isEmpty();
        }
    }

    @Test
    void ignoresAProcessThatIsNotExecutable() {
        assertThat(lint("isExecutable=\"false\"").findings()).isEmpty();
    }

    @Test
    void ignoresAProcessThatOmitsIsExecutableBecauseANewDeploymentDoesNotDeployIt() {
        assertThat(lint("").findings()).isEmpty();
    }
}
