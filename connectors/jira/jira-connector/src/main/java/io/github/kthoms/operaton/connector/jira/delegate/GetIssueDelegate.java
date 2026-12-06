/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.delegate;

import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;

/** Runs {@code jira-get-issue}. Parameters and results: see {@link AbstractJiraDelegate} and the README. */
public class GetIssueDelegate extends AbstractJiraDelegate {

    /** Finds the instances through the engine that runs the task. */
    public GetIssueDelegate() {
        super(JiraAction.GET_ISSUE, null);
    }

    public GetIssueDelegate(JiraInstanceRegistry registry) {
        super(JiraAction.GET_ISSUE, registry);
    }
}
