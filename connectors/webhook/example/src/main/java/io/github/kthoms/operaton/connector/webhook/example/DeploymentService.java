/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.example;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Deploys the approved and paid release (the example only records it). Thread-safe. */
@Component("deploymentService")
public class DeploymentService implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(DeploymentService.class);

    private final List<String> deployedCommits = new CopyOnWriteArrayList<>();

    @Override
    public void execute(DelegateExecution execution) {
        String commit = execution.getProcessBusinessKey();
        LOG.info("Deploying {} at commit {}", execution.getVariable("repository"), commit);
        deployedCommits.add(commit);
        execution.setVariable("deployed", true);
    }

    /** The commits deployed so far. */
    public List<String> deployedCommits() {
        return List.copyOf(deployedCommits);
    }
}
