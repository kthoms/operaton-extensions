/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.delegate;

import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;

/** Runs {@code jira-update-issue}. Parameters and results: see {@link AbstractJiraDelegate} and the README. */
public class UpdateIssueDelegate extends AbstractJiraDelegate {

    /** Finds the instances through the engine that runs the task. */
    public UpdateIssueDelegate() {
        super(JiraAction.UPDATE_ISSUE, null);
    }

    public UpdateIssueDelegate(JiraInstanceRegistry registry) {
        super(JiraAction.UPDATE_ISSUE, registry);
    }
}
