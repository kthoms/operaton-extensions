/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.delegate;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;

/** Runs {@code gitlab-pipeline-get}. Parameters and results: see {@link AbstractGitlabDelegate} and the README. */
public class PipelineGetDelegate extends AbstractGitlabDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PipelineGetDelegate() {
        super(GitlabAction.PIPELINE_GET, null);
    }

    public PipelineGetDelegate(GitlabAccountRegistry registry) {
        super(GitlabAction.PIPELINE_GET, registry);
    }
}
