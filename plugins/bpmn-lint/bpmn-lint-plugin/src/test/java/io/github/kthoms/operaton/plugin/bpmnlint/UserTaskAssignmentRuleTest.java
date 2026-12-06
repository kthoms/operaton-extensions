/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.flagged;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.UserTaskAssignmentRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UserTaskAssignmentRuleTest {

    private static final String ID = UserTaskAssignmentRule.ID;

    @Test
    void flagsAUserTaskNobodyCanFind() {
        assertThat(
                        flagged(
                                ID,
                                model(
                                        "<bpmn:userTask id=\"u\" name=\"Review\"/><bpmn:userTask id=\"v\" operaton:assignee=\"\"/>")))
                .containsExactly("u", "v");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "operaton:assignee=\"demo\"",
                "operaton:assignee=\"${initiator}\"",
                "operaton:candidateUsers=\"alice,bob\"",
                "operaton:candidateGroups=\"clerks\""
            })
    void acceptsAssigneeAndCandidates(String attributes) {
        assertThat(flagged(ID, model("<bpmn:userTask id=\"u\" name=\"Review\" " + attributes + "/>")))
                .isEmpty();
    }

    @Test
    void acceptsTheBpmnResourceRoleElements() {
        String task = """
                <bpmn:userTask id="u" name="Review">
                  <bpmn:potentialOwner><bpmn:resourceAssignmentExpression><bpmn:formalExpression>clerks</bpmn:formalExpression></bpmn:resourceAssignmentExpression></bpmn:potentialOwner>
                </bpmn:userTask>
                <bpmn:userTask id="w" name="Approve">
                  <bpmn:humanPerformer><bpmn:resourceAssignmentExpression><bpmn:formalExpression>alice</bpmn:formalExpression></bpmn:resourceAssignmentExpression></bpmn:humanPerformer>
                </bpmn:userTask>""";

        assertThat(flagged(ID, model(task))).isEmpty();
    }
}
