/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.delegate;

import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;

/** Runs {@code jira-add-comment}. Parameters and results: see {@link AbstractJiraDelegate} and the README. */
public class AddCommentDelegate extends AbstractJiraDelegate {

    /** Finds the instances through the engine that runs the task. */
    public AddCommentDelegate() {
        super(JiraAction.ADD_COMMENT, null);
    }

    public AddCommentDelegate(JiraInstanceRegistry registry) {
        super(JiraAction.ADD_COMMENT, registry);
    }
}
