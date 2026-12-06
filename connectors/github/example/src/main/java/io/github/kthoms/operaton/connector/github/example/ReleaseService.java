/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.example;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Entry point of the scenario: a release of the repository is requested for a commit. */
@Service
public class ReleaseService {

    public static final String PROCESS_KEY = "release-gate";

    private final RuntimeService runtimeService;
    private final String ciPollInterval;
    private final int maxCiAttempts;

    public ReleaseService(
            RuntimeService runtimeService,
            @Value("${release.ci-poll-interval:PT30S}") String ciPollInterval,
            @Value("${release.max-ci-attempts:20}") int maxCiAttempts) {
        this.runtimeService = runtimeService;
        this.maxCiAttempts = maxCiAttempts;
        this.ciPollInterval = ciPollInterval;
    }

    /**
     * Starts the release gate. The process checks the commit's statuses and check runs; when they are green
     * a release manager approves, the process creates the GitHub release {@code v<version>}, dispatches the
     * deploy workflow and comments on the tracking issue. When a check run has failed it opens a blocker issue;
     * while checks are still running it asks again every {@code release.ci-poll-interval}, at most {@code
     * release.max-ci-attempts} times; a commit without any status or check run, or whose checks do not finish in
     * time, goes to a release manager (task "Review missing CI result").
     *
     * @param version the version without the leading {@code v}, for example {@code 1.4.0}
     * @param commitSha the commit (or branch) to release
     * @param trackingIssue the number of the issue that tracks the release
     * @return the process instance id
     */
    public String request(String version, String commitSha, long trackingIssue) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("version", Objects.requireNonNull(version, "version is required"));
        variables.put("commitSha", Objects.requireNonNull(commitSha, "commitSha is required"));
        variables.put("trackingIssue", trackingIssue);
        variables.put("ciPollInterval", ciPollInterval);
        variables.put("maxCiAttempts", maxCiAttempts);
        variables.put("ciAttempts", 0);
        return runtimeService.startProcessInstanceByKey(PROCESS_KEY, variables).getId();
    }
}
