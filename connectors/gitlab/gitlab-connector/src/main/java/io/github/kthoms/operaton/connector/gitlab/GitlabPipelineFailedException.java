/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import java.util.List;

/**
 * A pipeline ended unsuccessfully and the call asked to fail on that ({@code failOnFailure}). Carries the
 * pipeline id, its final status and the names of its failed jobs; the message names them, so the incident
 * in Cockpit says which job broke. Never a BPMN error: the job fails and the engine's retry cycle applies.
 */
public class GitlabPipelineFailedException extends GitlabException {

    private static final long serialVersionUID = 1L;

    private final long pipelineId;
    private final String status;
    private final transient List<String> failedJobs;

    public GitlabPipelineFailedException(String message, long pipelineId, String status, List<String> failedJobs) {
        super(message);
        this.pipelineId = pipelineId;
        this.status = status;
        this.failedJobs = List.copyOf(failedJobs);
    }

    public long getPipelineId() {
        return pipelineId;
    }

    /** The final status: {@code failed} or {@code canceled}. */
    public String getStatus() {
        return status;
    }

    /** The names of the failed jobs, at most the first 10; empty when none failed (a canceled pipeline). */
    public List<String> getFailedJobs() {
        return failedJobs;
    }
}
