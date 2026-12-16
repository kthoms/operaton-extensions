/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.example;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Entry point of the scenario: a defect blocks a release, and the release pipeline is run once a manager approves. */
@Service
public class ReleaseService {

    public static final String PROCESS_KEY = "release-pipeline";

    private final RuntimeService runtimeService;
    private final String pipelineWait;
    private final String pipelinePollInterval;
    private final int maxPipelineChecks;

    public ReleaseService(
            RuntimeService runtimeService,
            @Value("${release.pipeline-wait:PT20S}") String pipelineWait,
            @Value("${release.pipeline-poll-interval:PT30S}") String pipelinePollInterval,
            @Value("${release.max-pipeline-checks:20}") int maxPipelineChecks) {
        this.runtimeService = runtimeService;
        this.pipelineWait = pipelineWait;
        this.pipelinePollInterval = pipelinePollInterval;
        this.maxPipelineChecks = maxPipelineChecks;
    }

    /**
     * The variables of the release pipeline, as a map. The process passes this map to {@code gitlab-pipeline-run}
     * instead of building JSON text around the version: a version that contains quotes stays one value.
     */
    public Map<String, String> pipelineVariables(String version) {
        return Map.of("VERSION", Objects.requireNonNull(version, "version is required"));
    }

    /**
     * Starts the release pipeline process. It opens a GitLab issue titled {@code defectTitle}, asks a release
     * manager for approval and then runs the pipeline of {@code ref} with the variable {@code VERSION}. It waits
     * for the pipeline {@code release.pipeline-wait} inside the call, then asks again every {@code
     * release.pipeline-poll-interval}, at most {@code release.max-pipeline-checks} times; a pipeline that failed
     * ends in an incident that names the failed job, and one that never finishes goes to a release manager.
     *
     * @param version the release version, for example {@code 1.4.0}; passed to the pipeline as {@code VERSION}
     * @param ref the branch or tag whose pipeline is run
     * @param defectTitle the title of the issue that records the blocking defect
     * @return the process instance id
     */
    public String request(String version, String ref, String defectTitle) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("version", Objects.requireNonNull(version, "version is required"));
        variables.put("ref", Objects.requireNonNull(ref, "ref is required"));
        variables.put("defectTitle", Objects.requireNonNull(defectTitle, "defectTitle is required"));
        variables.put("pipelineWait", pipelineWait);
        variables.put("pipelinePollInterval", pipelinePollInterval);
        variables.put("maxPipelineChecks", maxPipelineChecks);
        variables.put("pipelineChecks", 0);
        return runtimeService.startProcessInstanceByKey(PROCESS_KEY, variables).getId();
    }
}
