/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.parse;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.process;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.xml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.xml.ModelParseException;

class BpmnLinterTest {

    /** A rule that flags every process, to observe what the linter does with rules. */
    public static class ProcessRule implements LintRule {
        private final String id;
        private final Severity severity;

        public ProcessRule() {
            this("service-rule", Severity.WARNING);
        }

        ProcessRule(String id, Severity severity) {
            this.id = id;
            this.severity = severity;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String description() {
            return "flags every process";
        }

        @Override
        public Severity defaultSeverity() {
            return severity;
        }

        @Override
        public void check(BpmnModelInstance model, LintContext context) {
            model.getModelElementsByType(org.operaton.bpm.model.bpmn.instance.Process.class)
                    .forEach(process -> context.report(process, "process found in " + context.resource()));
        }
    }

    private static final String UNNAMED_TASK = "<bpmn:userTask id=\"u\" operaton:assignee=\"demo\"/>";

    @Test
    void aCleanModelHasNoFindings() {
        String clean =
                "<bpmn:startEvent id=\"s\" name=\"Start\"/><bpmn:userTask id=\"u\" name=\"Work\" operaton:assignee=\"demo\"/>";

        LintReport report = BpmnLinter.withDefaults().lint("clean.bpmn", model(clean));

        assertThat(report.isEmpty()).isTrue();
        assertThat(report.format()).isEmpty();
    }

    @Test
    void reportsTheRuleIdResourceAndElementOfEveryFinding() {
        LintReport report = BpmnLinter.withDefaults().lint("order.bpmn", model(UNNAMED_TASK));

        assertThat(report.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo("element-name");
            assertThat(finding.resource()).isEqualTo("order.bpmn");
            assertThat(finding.elementId()).isEqualTo("u");
        });
        assertThat(report.format()).isEqualTo("[WARNING] element-name order.bpmn#u: userTask has no name.");
        assertThat(report.hasWarnings()).isTrue();
        assertThat(report.hasErrors()).isFalse();
    }

    @Test
    void anOverrideChangesTheSeverityAndOffDisablesTheRule() {
        BpmnModelInstance model = model(UNNAMED_TASK);

        assertThat(BpmnLinter.builder()
                        .severity("element-name", Severity.ERROR)
                        .build()
                        .lint("m.bpmn", model)
                        .errors())
                .hasSize(1);
        assertThat(BpmnLinter.builder()
                        .severity("element-name", Severity.OFF)
                        .build()
                        .lint("m.bpmn", model)
                        .findings())
                .isEmpty();
    }

    @Test
    void aSeverityForAnUnknownRuleFailsLoudly() {
        assertThatThrownBy(() -> BpmnLinter.builder()
                        .severity("element-nam", Severity.OFF)
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown lint rule 'element-nam'")
                .hasMessageContaining("element-name");
    }

    @Test
    void aDuplicateRuleIdFailsLoudly() {
        assertThatThrownBy(() -> BpmnLinter.builder()
                        .rule(new ProcessRule("element-name", Severity.ERROR))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("duplicate lint rule id 'element-name'");
    }

    @Test
    void aRuleWithABlankIdFailsLoudly() {
        assertThatThrownBy(() -> BpmnLinter.builder()
                        .rule(new ProcessRule(" ", Severity.ERROR))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blank id");
    }

    @Test
    void customRulesRunAndCanBeTunedLikeBuiltInOnes() {
        BpmnLinter linter = BpmnLinter.builder()
                .builtInRules(false)
                .rule(new ProcessRule("mine", Severity.WARNING))
                .severity("mine", Severity.ERROR)
                .build();

        LintReport report = linter.lint("a.bpmn", model(UNNAMED_TASK));

        assertThat(report.errors()).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo("mine");
            assertThat(finding.elementId()).isEqualTo("p");
            assertThat(finding.message()).isEqualTo("process found in a.bpmn");
        });
    }

    @Test
    void aRuleThatThrowsFailsTheRunInsteadOfBeingSkipped() {
        LintRule broken = new ProcessRule("broken", Severity.ERROR) {
            @Override
            public void check(BpmnModelInstance model, LintContext context) {
                throw new IllegalStateException("rule defect");
            }
        };
        BpmnLinter linter = BpmnLinter.builder().rule(broken).build();

        assertThatThrownBy(() -> linter.lint("a.bpmn", model(UNNAMED_TASK)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("rule defect");
    }

    @Test
    void loadsRulesRegisteredAsJavaServices(@TempDir Path dir) throws IOException {
        Path services = Files.createDirectories(dir.resolve("META-INF/services"));
        Files.writeString(services.resolve(LintRule.class.getName()), ProcessRule.class.getName() + "\n");

        try (URLClassLoader loader =
                new URLClassLoader(new URL[] {dir.toUri().toURL()}, BpmnLinterTest.class.getClassLoader())) {
            BpmnLinter linter = BpmnLinter.builder().loadServiceRules(loader).build();

            assertThat(linter.rules()).extracting(LintRule::id).contains("service-rule", "element-name");
            assertThat(linter.lint("a.bpmn", model(UNNAMED_TASK)).findings())
                    .extracting(Finding::ruleId)
                    .contains("service-rule");
        }
    }

    @Test
    void lintsAParsedDocumentFromAStream() {
        byte[] xml = xml(process(UNNAMED_TASK)).getBytes(StandardCharsets.UTF_8);

        LintReport report = BpmnLinter.withDefaults().lint("stream.bpmn", new ByteArrayInputStream(xml));

        assertThat(report.findings()).extracting(Finding::resource).containsOnly("stream.bpmn");
    }

    @Test
    void aDocumentThatIsNotBpmnFailsLoudly() {
        assertThatThrownBy(() -> BpmnLinter.withDefaults()
                        .lint("bad.bpmn", new ByteArrayInputStream("<not-bpmn".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ModelParseException.class);
    }

    @Test
    void lintsSeveralResourcesInOrderAndAttributesFindingsToThem() {
        Map<String, BpmnModelInstance> deployment = new LinkedHashMap<>();
        deployment.put(
                "a.bpmn",
                parse(xml(process("a", "isExecutable=\"true\" operaton:historyTimeToLive=\"P1D\"", UNNAMED_TASK))));
        deployment.put(
                "b.bpmn",
                parse(xml(process("b", "isExecutable=\"true\" operaton:historyTimeToLive=\"P1D\"", UNNAMED_TASK))));

        LintReport report = BpmnLinter.withDefaults().lint(deployment);

        assertThat(report.findings()).extracting(Finding::resource).containsExactly("a.bpmn", "b.bpmn");
    }

    @Test
    void findingsInProcessesTheEngineWouldNotDeployAreDropped() {
        String flawed = "<bpmn:serviceTask id=\"t\"/><bpmn:userTask id=\"u\"/>";
        Map<String, BpmnModelInstance> deployment = new LinkedHashMap<>();
        deployment.put("off.bpmn", parse(xml(process("off", "isExecutable=\"false\"", flawed))));
        deployment.put("absent.bpmn", parse(xml(process("absent", "", flawed))));

        assertThat(BpmnLinter.withDefaults().lint(deployment).findings()).isEmpty();
        // the same flaws in an executable process are found
        assertThat(BpmnLinter.withDefaults()
                        .lint("on.bpmn", parse(xml(process("on", "isExecutable=\"true\"", flawed))))
                        .errors())
                .extracting(Finding::ruleId)
                .containsExactly("service-task-implementation");
    }

    @Test
    void aProcessThatIsNotExecutableIsNotACallTarget() {
        Map<String, BpmnModelInstance> deployment = new LinkedHashMap<>();
        deployment.put(
                "caller.bpmn", model("<bpmn:callActivity id=\"call\" name=\"Call\" calledElement=\"billing\"/>"));
        deployment.put("billing.bpmn", parse(xml(process("billing", "isExecutable=\"false\"", ""))));

        assertThat(Models.only("call-activity-called-element").lint(deployment).findings())
                .extracting(Finding::elementId)
                .containsExactly("call");
    }
}
