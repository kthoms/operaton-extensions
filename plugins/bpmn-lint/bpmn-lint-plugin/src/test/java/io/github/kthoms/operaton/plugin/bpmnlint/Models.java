/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.BuiltInRules;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Test helpers: BPMN as XML text, and a linter that runs exactly one built-in rule. */
final class Models {

    static final String HEADER = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                              xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                              targetNamespace="http://example.com/lint">
            """;

    private Models() {}

    static String xml(String body) {
        return HEADER + body + "</bpmn:definitions>";
    }

    /** An executable process {@code p} with a history time to live, containing the given elements. */
    static String process(String elements) {
        return process("p", "isExecutable=\"true\" operaton:historyTimeToLive=\"P30D\"", elements);
    }

    static String process(String id, String attributes, String elements) {
        return "<bpmn:process id=\"" + id + "\" " + attributes + ">" + elements + "</bpmn:process>";
    }

    static BpmnModelInstance parse(String xml) {
        return Bpmn.readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    /** Parses a process made of the given elements. */
    static BpmnModelInstance model(String elements) {
        return parse(xml(process(elements)));
    }

    /** A linter with every built-in rule but {@code ruleId} switched off. */
    static BpmnLinter only(String ruleId) {
        BpmnLinter.Builder builder = BpmnLinter.builder();
        for (LintRule rule : BuiltInRules.all()) {
            if (!rule.id().equals(ruleId)) {
                builder.severity(rule.id(), Severity.OFF);
            }
        }
        return builder.build();
    }

    /** Lints the model with one rule and returns the element ids of the findings, in order. */
    static java.util.List<String> flagged(String ruleId, BpmnModelInstance model) {
        return only(ruleId).lint("test.bpmn", model).findings().stream()
                .map(Finding::elementId)
                .toList();
    }

    static LintReport report(String ruleId, BpmnModelInstance model) {
        return only(ruleId).lint("test.bpmn", model);
    }
}
