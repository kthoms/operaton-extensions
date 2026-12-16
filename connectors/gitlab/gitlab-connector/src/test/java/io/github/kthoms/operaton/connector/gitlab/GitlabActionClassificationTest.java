/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between operations that create something and the others decides which delegate call is refused before it
 * is made when the engine cannot store a JSON object value (see the README, "Repeated service tasks and duplicate side
 * effects"). Every operation is classified here, so a new one fails this test until someone decides.
 */
class GitlabActionClassificationTest {

    private static final Map<GitlabAction, Boolean> CREATES = new EnumMap<>(GitlabAction.class);

    static {
        CREATES.put(GitlabAction.ISSUE_CREATE, true);
        CREATES.put(GitlabAction.ISSUE_UPDATE, false);
        CREATES.put(GitlabAction.COMMENT_CREATE, true);
        CREATES.put(GitlabAction.MR_CREATE, true);
        CREATES.put(GitlabAction.PIPELINE_RUN, true);
        CREATES.put(GitlabAction.PIPELINE_GET, false);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CREATES.keySet()).containsExactlyInAnyOrder(GitlabAction.values());
    }

    @ParameterizedTest
    @EnumSource(GitlabAction.class)
    void anOperationCreatesExactlyWhenTheTableSaysSo(GitlabAction action) {
        assertThat(action.createsOnGitlab()).as(action.id()).isEqualTo(CREATES.get(action));
    }
}
