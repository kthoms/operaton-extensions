/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing Jira decides which delegate call is refused before it is made when the
 * engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test until
 * someone decides which side it is on.
 */
class JiraActionClassificationTest {

    private static final Map<JiraAction, Boolean> CHANGES = new EnumMap<>(JiraAction.class);

    static {
        CHANGES.put(JiraAction.CREATE_ISSUE, true);
        CHANGES.put(JiraAction.GET_ISSUE, false);
        CHANGES.put(JiraAction.UPDATE_ISSUE, true);
        CHANGES.put(JiraAction.SEARCH_ISSUES, false);
        CHANGES.put(JiraAction.TRANSITION_ISSUE, true);
        CHANGES.put(JiraAction.ADD_COMMENT, true);
        CHANGES.put(JiraAction.ASSIGN_ISSUE, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(JiraAction.values());
    }

    @ParameterizedTest
    @EnumSource(JiraAction.class)
    void anOperationChangesJiraExactlyWhenTheTableSaysSo(JiraAction action) {
        assertThat(action.changesJira()).as(action.id()).isEqualTo(CHANGES.get(action));
    }
}
