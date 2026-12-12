/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.github.internal.GithubAction;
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
class GithubActionClassificationTest {

    private static final Map<GithubAction, Boolean> CREATES = new EnumMap<>(GithubAction.class);

    static {
        CREATES.put(GithubAction.ISSUE_CREATE, true);
        CREATES.put(GithubAction.ISSUE_UPDATE, false);
        CREATES.put(GithubAction.ISSUE_CLOSE, false);
        CREATES.put(GithubAction.ISSUE_COMMENT, true);
        CREATES.put(GithubAction.LABELS_ADD, false);
        CREATES.put(GithubAction.PR_CREATE, true);
        CREATES.put(GithubAction.PR_GET, false);
        CREATES.put(GithubAction.COMMIT_STATUS, false);
        CREATES.put(GithubAction.WORKFLOW_DISPATCH, true);
        CREATES.put(GithubAction.RELEASE_CREATE, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CREATES.keySet()).containsExactlyInAnyOrder(GithubAction.values());
    }

    @ParameterizedTest
    @EnumSource(GithubAction.class)
    void anOperationCreatesExactlyWhenTheTableSaysSo(GithubAction action) {
        assertThat(action.createsOnGithub()).as(action.id()).isEqualTo(CREATES.get(action));
    }
}
