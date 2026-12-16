/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.internal;

import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.RepositoryService;

/**
 * The expected deployments are loaded: at least {@code minimumDeployments} deployments exist and a process
 * definition exists for every required key.
 */
public final class DeploymentsCheck implements Check {

    private final RepositoryService repositoryService;
    private final int minimumDeployments;
    private final List<String> requiredProcessDefinitionKeys;

    public DeploymentsCheck(
            RepositoryService repositoryService, int minimumDeployments, List<String> requiredProcessDefinitionKeys) {
        this.repositoryService = repositoryService;
        this.minimumDeployments = minimumDeployments;
        this.requiredProcessDefinitionKeys = requiredProcessDefinitionKeys;
    }

    @Override
    public String name() {
        return "deployments";
    }

    @Override
    public Outcome evaluate() {
        long deployments = repositoryService.createDeploymentQuery().count();
        List<String> problems = new ArrayList<>();
        if (deployments < minimumDeployments) {
            problems.add(deployments + " deployments loaded, at least " + minimumDeployments + " required");
        }
        List<String> missing = new ArrayList<>();
        for (String key : requiredProcessDefinitionKeys) {
            if (repositoryService
                            .createProcessDefinitionQuery()
                            .processDefinitionKey(key)
                            .count()
                    == 0) {
                missing.add(key);
            }
        }
        if (!missing.isEmpty()) {
            problems.add("no process definition for key(s) " + missing);
        }
        if (!problems.isEmpty()) {
            return Outcome.down(String.join("; ", problems));
        }
        return Outcome.up(deployments + " deployments loaded, " + requiredProcessDefinitionKeys.size()
                + " required process definition key(s) present");
    }
}
