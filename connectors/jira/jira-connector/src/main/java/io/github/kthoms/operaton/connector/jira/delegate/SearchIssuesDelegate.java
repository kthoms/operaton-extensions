/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.delegate;

import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;

/** Runs {@code jira-search-issues}. Parameters and results: see {@link AbstractJiraDelegate} and the README. */
public class SearchIssuesDelegate extends AbstractJiraDelegate {

    /** Finds the instances through the engine that runs the task. */
    public SearchIssuesDelegate() {
        super(JiraAction.SEARCH_ISSUES, null);
    }

    public SearchIssuesDelegate(JiraInstanceRegistry registry) {
        super(JiraAction.SEARCH_ISSUES, registry);
    }
}
