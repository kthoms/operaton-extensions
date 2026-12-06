/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.delegate;

import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;

/** Runs {@code jira-create-issue}. Parameters and results: see {@link AbstractJiraDelegate} and the README. */
public class CreateIssueDelegate extends AbstractJiraDelegate {

    /** Finds the instances through the engine that runs the task. */
    public CreateIssueDelegate() {
        super(JiraAction.CREATE_ISSUE, null);
    }

    public CreateIssueDelegate(JiraInstanceRegistry registry) {
        super(JiraAction.CREATE_ISSUE, registry);
    }
}
